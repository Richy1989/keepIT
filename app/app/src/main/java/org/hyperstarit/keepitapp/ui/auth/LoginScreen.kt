package org.hyperstarit.keepitapp.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.hyperstarit.keepitapp.data.LoginRefusedException
import org.hyperstarit.keepitapp.data.ServerAddress
import org.hyperstarit.keepitapp.data.SessionRepository
import org.hyperstarit.keepitapp.data.offline.syncProblemOf
import org.hyperstarit.keepitapp.data.apiErrorMessage
import org.hyperstarit.keepitapp.ui.settings.AboutContent
import org.hyperstarit.keepitapp.ui.theme.KeepItColors
import org.hyperstarit.keepitapp.ui.theme.accentButtonColors

/**
 * Sign-in / sign-up, the phone twin of the web's AuthPage: a centered card on the dark canvas with
 * the keepIT wordmark. Adds a server-URL field (self-hosted deployments differ per user; the
 * emulator talks to the host machine via http://10.0.2.2:5025) persisted for next launch, and the
 * way into standalone mode for someone with no server at all.
 *
 * The same form connects a server to a standalone device later. [onCancelConnect] is non-null
 * then: the screen says where the notes are going and offers a way back instead of standalone.
 *
 * [unsyncedChanges] counts changes still queued for a server whose session expired. Standalone
 * starts from an empty device, so choosing it asks first — those changes exist nowhere else, and
 * signing back in is how to keep them.
 *
 * An account with two-factor authentication on signs in in two steps, as on the web: the password,
 * then — once the server has said it was right — the code from the authenticator app, sent with
 * the whole sign-in again.
 */
@Composable
fun LoginScreen(
    session: SessionRepository,
    onCancelConnect: (() -> Unit)? = null,
    unsyncedChanges: Int = 0,
) {
    val connecting = onCancelConnect != null
    var confirmDiscard by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    var serverUrl by rememberSaveable { mutableStateOf(session.serverUrl ?: "") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf("") }
    var registerMode by rememberSaveable { mutableStateOf(false) }
    // Forgot-password: request the reset link here; the reset completes in the browser via the
    // emailed link (there is no native reset screen on purpose — the link targets the web app).
    var forgotMode by rememberSaveable { mutableStateOf(false) }
    var resetRequested by rememberSaveable { mutableStateOf(false) }
    // The password was right and the account wants its authenticator code too.
    var codeStep by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    // A recovery code has letters in it, so it gets the full keyboard; an app's code, the number pad.
    var recoveryCode by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun leaveCodeStep() {
        codeStep = false
        code = ""
        recoveryCode = false
    }

    // A server found only without encryption, while the question whether to use it is up.
    var askUnencrypted by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy || serverUrl.isBlank() || email.isBlank() || (!forgotMode && password.isBlank())) return
        if (codeStep && code.isBlank()) return
        busy = true
        error = null
        scope.launch {
            when (val server = session.findServer(serverUrl)) {
                // Shown as found, so it is looked for once and the user sees what they connect to.
                is ServerAddress.Found -> serverUrl = server.url
                is ServerAddress.OnlyUnencrypted -> askUnencrypted = server.url
                is ServerAddress.NotFound -> error = syncProblemOf(server.cause, serverUrl.trim()).message + "."
                ServerAddress.Invalid -> error = "That isn't a server address."
            }
            if (error != null || askUnencrypted != null) {
                busy = false
                return@launch
            }
            if (forgotMode) {
                session.requestPasswordReset(serverUrl, email.trim())
                    .onSuccess { resetRequested = true }
                    .onFailure { error = apiErrorMessage(it, "Could not request a reset link.") }
            } else {
                val result = if (registerMode) {
                    session.register(serverUrl, email.trim(), password, displayName)
                } else {
                    session.login(serverUrl, email.trim(), password, code.takeIf { codeStep })
                }
                result.onFailure {
                    if (it is LoginRefusedException && it.twoFactorRequired) {
                        // The first answer is the next step, not a failure; on the code step it is a wrong code.
                        if (codeStep) error = it.message else codeStep = true
                    } else {
                        // Anything else on the code step (the account locked by wrong codes, say) starts over.
                        if (codeStep) leaveCodeStep()
                        error = apiErrorMessage(
                            it,
                            if (registerMode) "Could not create the account." else "Invalid email or password.",
                        )
                    }
                }
            }
            busy = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            color = KeepItColors.Surface,
            shape = MaterialTheme.shapes.large,
            border = androidx.compose.foundation.BorderStroke(1.dp, KeepItColors.BorderSubtle),
        ) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "keepIT",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = KeepItColors.AccentInk,
                )
                Text(
                    text = when {
                        forgotMode -> "Reset your password"
                        registerMode -> "Create your account"
                        codeStep -> "Two-factor authentication"
                        connecting -> "Connect to a server"
                        else -> "Welcome back"
                    },
                    color = KeepItColors.TextMuted,
                )
                if (codeStep) {
                    TwoFactorCodeStep(
                        code = code,
                        onCodeChange = { code = it },
                        recoveryCode = recoveryCode,
                        onToggleRecoveryCode = { recoveryCode = !recoveryCode; code = "" },
                        error = error,
                        busy = busy,
                        onSubmit = ::submit,
                        onBack = { leaveCodeStep(); error = null },
                    )
                    return@Column
                }
                if (connecting && !forgotMode) {
                    Text(
                        text = "The notes, lists, reminders and images on this device are uploaded " +
                            "to the account you sign in to, alongside anything already in it.",
                        color = KeepItColors.TextFaint,
                        fontSize = 13.sp,
                    )
                }

                if (forgotMode && resetRequested) {
                    Text(
                        text = "If an account exists for ${email.trim()}, a reset link is on its " +
                            "way (valid for 2 hours). Open it, choose a new password, then sign " +
                            "in here.",
                        color = KeepItColors.AccentInk,
                        fontSize = 13.sp,
                    )
                    Button(
                        onClick = { forgotMode = false; resetRequested = false; error = null },
                        modifier = Modifier.fillMaxWidth(),
                        colors = accentButtonColors(),
                    ) {
                        Text("Back to sign in")
                    }
                    return@Column
                }

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("notes.example.com") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (registerMode) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Display name (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (!forgotMode) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                error?.let {
                    Text(text = it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }

                Button(
                    onClick = ::submit,
                    enabled = !busy && serverUrl.isNotBlank() && email.isNotBlank() &&
                        (forgotMode || password.isNotBlank()),
                    modifier = Modifier.fillMaxWidth(),
                    colors = accentButtonColors(),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(2.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Text(
                            when {
                                forgotMode -> "Send reset link"
                                registerMode -> "Create account"
                                else -> "Sign in"
                            },
                        )
                    }
                }
                if (registerMode) {
                    // As on the web: creating an account accepts the terms (what may be shared).
                    Text(
                        text = buildAnnotatedString {
                            append("By creating an account you accept the ")
                            withLink(
                                LinkAnnotation.Url(
                                    AboutContent.TERMS_URL,
                                    TextLinkStyles(SpanStyle(color = KeepItColors.AccentInk, fontWeight = FontWeight.Medium)),
                                ),
                            ) { append("terms of use") }
                            append(".")
                        },
                        color = KeepItColors.TextMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (forgotMode) {
                    TextButton(onClick = { forgotMode = false; error = null }) {
                        Text(text = "Back to sign in", color = KeepItColors.TextMuted)
                    }
                } else {
                    TextButton(onClick = { registerMode = !registerMode; error = null }) {
                        Text(
                            text = if (registerMode) "Have an account? Sign in" else "New here? Create an account",
                            color = KeepItColors.TextMuted,
                        )
                    }
                    if (!registerMode) {
                        TextButton(onClick = { forgotMode = true; error = null }) {
                            Text(text = "Forgot password?", color = KeepItColors.TextMuted)
                        }
                    }
                    if (onCancelConnect != null) {
                        TextButton(onClick = onCancelConnect, enabled = !busy) {
                            Text(text = "Cancel — keep using this device only", color = KeepItColors.TextMuted)
                        }
                    } else {
                        // No server at all: notes stay on this device, and can move to one later.
                        TextButton(
                            onClick = {
                                if (unsyncedChanges > 0) confirmDiscard = true else session.startStandalone()
                            },
                            enabled = !busy,
                        ) {
                            Text(text = "Use without a server", color = KeepItColors.TextMuted)
                        }
                    }
                }
            }
        }
    }

    askUnencrypted?.let { url ->
        AlertDialog(
            onDismissRequest = { askUnencrypted = null },
            containerColor = KeepItColors.Surface,
            title = { Text("Connect without encryption?") },
            text = {
                Text(
                    text = "This server has no secure connection (https). Your password and your notes " +
                        "can be read by anyone on the network in between. That can be fine at home; " +
                        "over the internet or on someone else's Wi-Fi it isn't.",
                    color = KeepItColors.TextMuted,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        askUnencrypted = null
                        serverUrl = url
                        submit()
                    },
                ) {
                    Text("Connect anyway", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { askUnencrypted = null }) {
                    Text("Cancel", color = KeepItColors.TextMuted)
                }
            },
        )
    }

    if (confirmDiscard) {
        val changes = if (unsyncedChanges == 1) "1 change hasn't" else "$unsyncedChanges changes haven't"
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = KeepItColors.Surface,
            title = { Text("Discard unsynced changes?") },
            text = {
                Text(
                    text = "$changes reached your server yet. Standalone mode starts with an empty " +
                        "device and discards them — sign in again to keep them.",
                    color = KeepItColors.TextMuted,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDiscard = false
                        session.startStandalone()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text("Cancel", color = KeepItColors.TextMuted)
                }
            },
        )
    }
}

/**
 * The second step of a two-factor sign-in: the code from the authenticator app, or — for a lost
 * phone — one of the recovery codes, which gets the full keyboard since it has letters in it. Both
 * are password keyboards, shown in clear: a keyboard neither suggests nor learns what is typed into
 * one, and a recovery code is a secret it has no business keeping.
 */
@Composable
private fun TwoFactorCodeStep(
    code: String,
    onCodeChange: (String) -> Unit,
    recoveryCode: Boolean,
    onToggleRecoveryCode: () -> Unit,
    error: String?,
    busy: Boolean,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(recoveryCode) { focus.requestFocus() }

    Text(
        text = if (recoveryCode) {
            "Enter one of the recovery codes you saved when you turned two-factor authentication on."
        } else {
            "Enter the code your authenticator app shows for keepIT."
        },
        color = KeepItColors.TextFaint,
        fontSize = 13.sp,
    )
    OutlinedTextField(
        value = code,
        onValueChange = onCodeChange,
        label = { Text(if (recoveryCode) "Recovery code" else "Code") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (recoveryCode) KeyboardType.Password else KeyboardType.NumberPassword,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    error?.let {
        Text(text = it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
    }
    Button(
        onClick = onSubmit,
        enabled = !busy && code.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
        colors = accentButtonColors(),
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.padding(2.dp),
                strokeWidth = 2.dp,
                color = LocalContentColor.current,
            )
        } else {
            Text("Verify")
        }
    }
    TextButton(onClick = onToggleRecoveryCode, enabled = !busy) {
        Text(
            text = if (recoveryCode) "Use the code from my app" else "Lost your phone? Use a recovery code",
            color = KeepItColors.TextMuted,
        )
    }
    TextButton(onClick = onBack, enabled = !busy) {
        Text(text = "Back", color = KeepItColors.TextMuted)
    }
}
