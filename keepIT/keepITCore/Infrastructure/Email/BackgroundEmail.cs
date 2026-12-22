using System.Collections.Concurrent;

namespace keepITCore.Infrastructure.Email;

/// <summary>
/// Sends an email after the request that asked for it has been answered. Handing a message to an
/// SMTP server takes a second or so, and a password-reset request that waited for it answered later
/// for an email with an account than for one without, which told the two apart. On shutdown, what is
/// still being sent is waited for.
/// </summary>
public sealed class BackgroundEmail(IServiceScopeFactory scopes, ILogger<BackgroundEmail> logger) : IHostedService
{
    private readonly ConcurrentDictionary<Task, byte> _sending = new();

    /// <summary>Starts sending; a failure is logged, since nobody is left to tell.</summary>
    public void Send(string toEmail, string subject, string textBody)
    {
        var task = Task.Run(async () =>
        {
            try
            {
                using var scope = scopes.CreateScope();
                await scope.ServiceProvider.GetRequiredService<IEmailSender>().SendAsync(toEmail, subject, textBody);
            }
            catch (Exception ex)
            {
                logger.LogError(ex, "Failed to deliver an email: {Subject}", subject);
            }
        });
        _sending[task] = 0;
        task.ContinueWith(t => _sending.TryRemove(t, out _), TaskScheduler.Default);
    }

    /// <summary>Waits until everything handed over so far has been sent or has failed.</summary>
    public Task IdleAsync() => Task.WhenAll(_sending.Keys);

    public Task StartAsync(CancellationToken cancellationToken) => Task.CompletedTask;

    public Task StopAsync(CancellationToken cancellationToken) => Task.WhenAny(IdleAsync(), Task.Delay(-1, cancellationToken));
}
