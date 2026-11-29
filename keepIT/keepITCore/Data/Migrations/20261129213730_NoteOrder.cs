using Microsoft.EntityFrameworkCore.Migrations;

#nullable disable

namespace keepITCore.Data.Migrations
{
    /// <inheritdoc />
    public partial class NoteOrder : Migration
    {
        /// <inheritdoc />
        protected override void Up(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.AddColumn<string>(
                name: "NoteOrder",
                table: "UserSettings",
                type: "character varying(16)",
                maxLength: 16,
                nullable: false,
                defaultValue: "updated");

            migrationBuilder.AddColumn<string>(
                name: "SortKey",
                table: "NoteUserStates",
                type: "text",
                nullable: true);
        }

        /// <inheritdoc />
        protected override void Down(MigrationBuilder migrationBuilder)
        {
            migrationBuilder.DropColumn(
                name: "NoteOrder",
                table: "UserSettings");

            migrationBuilder.DropColumn(
                name: "SortKey",
                table: "NoteUserStates");
        }
    }
}
