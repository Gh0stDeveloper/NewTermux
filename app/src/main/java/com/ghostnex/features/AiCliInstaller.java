package com.ghostnex.features;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.ghostnex.termux.R;
import com.termux.shared.interact.GhostNexDialogs;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Item 8 (ronda 2): detection + install flow for the drawer "Claude" /
 * "Gemini" command buttons (TermuxActivity.setupDrawerCommandButtons()).
 *
 * <p>Why this exists: a clean install has no {@code claude} or {@code gemini}
 * binary — the bootstrap ships no nodejs/npm — so tapping those drawer
 * buttons used to just print "command not found" and leave an empty prompt.
 * The click listener now detects the binary in Java (no shell execution)
 * before writing anything, and offers to install it.
 *
 * <p>Detection is by the first token of the command (not the button index),
 * so it keeps working if the user renames or reorders the drawer buttons.
 *
 * <p>Tokens / API keys: this class never asks for, reads, or stores any
 * token. After installation the CLI itself runs its own first-run flow
 * (Claude: OAuth login or ANTHROPIC_API_KEY, state in ~/.claude/;
 * Gemini: Google login or GEMINI_API_KEY, state in ~/.gemini/). The user
 * configures them in the terminal.
 */
public final class AiCliInstaller {

    public static final String CLAUDE = "claude";
    public static final String GEMINI = "gemini";

    /** Display names used in the dialog title and the post-install summary. */
    public static final String CLAUDE_DISPLAY_NAME = "Claude Code";
    public static final String GEMINI_DISPLAY_NAME = "Gemini CLI";

    /** npm packages installed from the official registries (no root needed). */
    public static final String CLAUDE_NPM_PACKAGE = "@anthropic-ai/claude-code";
    public static final String GEMINI_NPM_PACKAGE = "@google/gemini-cli";

    private AiCliInstaller() {
    }

    /**
     * Receives the install script to run in the terminal when the user taps
     * "Install" in {@link #showNotInstalledDialog(Context, String, String,
     * InstallScriptRunner)}. The caller owns writing it to the current
     * session (this class must not reach into the activity's terminal view).
     */
    public interface InstallScriptRunner {
        void runInstallScript(String script);
    }

    /**
     * Shows the "CLI is not installed" dialog for the drawer Claude/Gemini
     * buttons: title + message, "Install" (positive), "Just open terminal"
     * (neutral, writes nothing) and "Cancel" (negative). The positive button
     * builds the visible install script (Node.js only if node/npm are
     * missing, then the CLI from npm, guarded by {@code command -v} so a
     * failed step never claims success) and hands it to {@code scriptRunner}.
     *
     * <p>Bug 2 (ronda ghostnex-11): this dialog was built with
     * {@code GhostNexDialogs.alertBuilder} (framework {@code
     * android.app.AlertDialog.Builder}), which ignores the M2 dialog
     * overlay's {@code backgroundTint}/{@code colorSurface} for its window
     * background — the overlay chain bottoms out at the light AppCompat
     * dialog background, so the dialog rendered WHITE, while its title and
     * message resolved to the light text of the dark activity theme:
     * white-on-white, only the blue accent buttons visible. It is built
     * here with {@code GhostNexDialogs.materialBuilder}
     * (MaterialAlertDialogBuilder) instead, the same builder the battery
     * dialog and the bootstrap-error dialog use: it inflates Material's own
     * layout and applies {@code backgroundTint} = {@code colorSurface}
     * (#1E1E1E) and {@code colorOnSurface} (light text) explicitly, so the
     * dialog matches the other M2-safe dark dialogs. No new theme is needed:
     * the existing {@code GhostNexDialogTheme} overlay (parent {@code
     * ThemeOverlay.MaterialComponents.MaterialAlertDialog}, M2, literal
     * colors only — never Material3, per the ghostnex-6 crash rule) is
     * reused as-is, and the per-accent overlays keep working through
     * {@code GhostNexDialogs}.
     */
    @NonNull
    public static AlertDialog showNotInstalledDialog(@NonNull Context context,
            @NonNull String cli, @NonNull String command,
            @NonNull InstallScriptRunner scriptRunner) {
        final String displayName = displayName(cli);
        final boolean needNode = !isNodeInstalled();
        AlertDialog dialog = GhostNexDialogs.materialBuilder(context)
            .setTitle(context.getString(R.string.ai_cli_not_installed_title, displayName))
            .setMessage(context.getString(R.string.ai_cli_not_installed_message, displayName))
            .setPositiveButton(R.string.ai_cli_install, (d, w) -> {
                // Visible install script, in order:
                // Node.js from the official Termux repos
                // (only if node/npm are missing), then
                // the CLI from npm. The summary and the
                // original command only run if the binary
                // is actually there afterwards
                // (command -v guard): a failed step
                // leaves its error visible plus one
                // short line, and never claims success.
                // No retry loop. The CLI then runs its
                // own first-run flow for sign-in/token;
                // the app never asks for or stores tokens.
                StringBuilder script = new StringBuilder();
                for (String line : installCommands(cli, needNode)) {
                    script.append(line).append("\n");
                }
                script.append("if command -v ").append(cli).append(" >/dev/null 2>&1; then\n");
                script.append("echo \"").append(context.getString(R.string.ai_cli_install_done, displayName)).append("\"\n");
                script.append("echo \"").append(context.getString(R.string.ai_cli_install_auth_hint, displayName, apiKeyEnvVar(cli))).append("\"\n");
                script.append(command).append("\n");
                script.append("else\n");
                script.append("echo \"").append(context.getString(R.string.ai_cli_install_failed)).append("\"\n");
                script.append("fi\n");
                scriptRunner.runInstallScript(script.toString());
            })
            // "Just open terminal": keep the empty
            // session, write nothing.
            .setNeutralButton(R.string.ai_cli_terminal_only, null)
            // "Cancel": dismiss, session stays empty.
            .setNegativeButton(R.string.ai_cli_cancel, null)
            .show();
        GhostNexDialogs.tintButtons(dialog, context);
        return dialog;
    }

    /**
     * Canonical CLI name ({@code "claude"} / {@code "gemini"}) for a drawer
     * command, from its first token, or {@code null} for any other command.
     * Matching is case-insensitive and ignores leading whitespace.
     */
    public static String cliForCommand(String command) {
        if (command == null) return null;
        String trimmed = command.trim();
        if (trimmed.isEmpty()) return null;
        String firstToken = trimmed.split("\\s+", 2)[0].toLowerCase(Locale.US);
        if (CLAUDE.equals(firstToken)) return CLAUDE;
        if (GEMINI.equals(firstToken)) return GEMINI;
        return null;
    }

    /** Display name for a CLI returned by {@link #cliForCommand(String)}. */
    public static String displayName(String cli) {
        if (CLAUDE.equals(cli)) return CLAUDE_DISPLAY_NAME;
        if (GEMINI.equals(cli)) return GEMINI_DISPLAY_NAME;
        return cli;
    }

    /**
     * Environment variable holding the CLI's API key, for the post-install
     * hint only (e.g. {@code export ANTHROPIC_API_KEY=...} in ~/.zshrc).
     * The app never sets or stores it.
     */
    public static String apiKeyEnvVar(String cli) {
        if (CLAUDE.equals(cli)) return "ANTHROPIC_API_KEY";
        if (GEMINI.equals(cli)) return "GEMINI_API_KEY";
        return "";
    }

    /** True when the CLI binary exists under the Termux prefix ({@code $PREFIX/bin/<cli>}). */
    public static boolean isInstalled(String cli) {
        if (cli == null || cli.isEmpty()) return false;
        return new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/bin/" + cli).exists();
    }

    /** True when both {@code node} and {@code npm} exist under the Termux prefix. */
    public static boolean isNodeInstalled() {
        String binDir = TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/bin/";
        return new File(binDir + "node").exists() && new File(binDir + "npm").exists();
    }

    /**
     * Visible install commands, in order, one per line (no trailing newline).
     * Node.js comes from the official Termux repositories (no root) and is
     * only included when {@code needNode} is true; the CLI then comes from
     * npm. No retry loop is built in: if a step fails, the shell prints its
     * error and the caller must not claim success (see the
     * {@code command -v} guard in TermuxActivity).
     */
    public static List<String> installCommands(String cli, boolean needNode) {
        List<String> commands = new ArrayList<>();
        if (needNode) {
            commands.add("pkg update -y && pkg install -y nodejs");
        }
        if (CLAUDE.equals(cli)) {
            commands.add("npm install -g " + CLAUDE_NPM_PACKAGE);
        } else if (GEMINI.equals(cli)) {
            commands.add("npm install -g " + GEMINI_NPM_PACKAGE);
        }
        return commands;
    }
}
