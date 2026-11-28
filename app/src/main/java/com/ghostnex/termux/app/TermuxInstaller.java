package com.ghostnex.termux.app;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.system.Os;
import android.util.Pair;
import android.view.WindowManager;

import com.ghostnex.termux.BuildConfig;
import com.ghostnex.termux.R;
import com.termux.shared.interact.GhostNexDialogs;
import com.termux.shared.file.FileUtils;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.shared.termux.file.TermuxFileUtils;
import com.termux.shared.interact.MessageDialogUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.markdown.MarkdownUtils;
import com.termux.shared.errors.Error;
import com.termux.shared.android.PackageUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import com.ghostnex.features.NewTermuxSettings;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.termux.shared.termux.TermuxConstants.TERMUX_PREFIX_DIR;
import static com.termux.shared.termux.TermuxConstants.TERMUX_PREFIX_DIR_PATH;
import static com.termux.shared.termux.TermuxConstants.TERMUX_STAGING_PREFIX_DIR_PATH;

/**
 * Install the Termux bootstrap packages if necessary by following the below steps:
 * <p/>
 * (1) If a complete GhostNex bootstrap is already installed ($PREFIX is a symlink to
 * the app data dir and the sentinel files exist), repair the bootstrap symlinks
 * if needed (an app update may have restored the system {@code <data>/lib}
 * symlink) and be done. A partial install is detected by the sentinel files and
 * redone from scratch.
 * <p/>
 * (2) A progress dialog is shown with determinate download progress.
 * <p/>
 * (3) The stock bootstrap zip for the device architecture is downloaded from the
 * official termux-packages GitHub release to a temp file and verified with
 * SHA-256 while streaming. No internet or a failed verification shows a clear
 * error with a retry button. The zip is never held in memory.
 * <p/>
 * (4) The zip is extracted into a staging directory under the app data dir.
 * <p/>
 * (5) Every extracted file is patched in place: the baked-in old prefix
 * "/data/data/com.termux/files/usr" (31 chars) is replaced by the app data dir
 * with a trailing slash (31 chars) and the old home path by the app data dir +
 * "/h" (32 chars), because the new $PREFIX (40 chars) cannot fit in place.
 * <p/>
 * (6) The staging tree is moved to the app data dir root and the symlinks that
 * make the layout work are created: files/usr -> "..", {@code <data>/lib} ->
 * "files/bootstrap-lib", {@code <data>/h} -> "files/home". The symlinks listed
 * in SYMLINKS.txt are then created (their absolute targets were patched in
 * step 5).
 */
public final class TermuxInstaller {

    private static final String LOG_TAG = "TermuxInstaller";

    /*
     * Online bootstrap (Phase 3).
     *
     * The APK no longer embeds the bootstrap (it was ~100 MB). On first run the
     * stock bootstrap zip for the device architecture is downloaded from the
     * official termux-packages GitHub release, verified with SHA-256 and extracted.
     *
     * $PREFIX problem: the stock bootstrap binaries hardcode the old prefix
     * "/data/data/com.termux/files/usr" (31 chars) and home
     * "/data/data/com.termux/files/home" (32 chars). The new prefix
     * "/data/data/com.ghostnex.termux/files/usr" is 40 chars, so it cannot be
     * written over the old string in place (same-length patching only). The only
     * path that fits in 31 chars and that the app can write to is the app's own
     * data directory "/data/data/com.ghostnex.termux" (30 chars) plus a trailing
     * slash (31 chars total, "//" collapses in path resolution). The bootstrap is
     * therefore installed at the app data directory root, and $PREFIX
     * (files/usr) is a symlink to ".." so all existing app code that uses
     * TERMUX_PREFIX_DIR_PATH keeps working unchanged. $HOME is patched to
     * "/data/data/com.ghostnex.termux/h" (32 chars) with a "h" symlink to
     * "files/home".
     *
     * One collision: Android already owns "<data>/lib" (a symlink to the APK lib
     * dir, where the system keeps the app's own .so files). The bootstrap's lib/
     * tree therefore lives in "files/bootstrap-lib" and "<data>/lib" is replaced
     * by a symlink to it. The app's own native libraries are loaded from the APK
     * lib dir (nativeLibraryDir), not from "<data>/lib", so this is safe. App
     * updates may restore the system lib symlink; it is repaired on every start
     * by repairBootstrapSymlinks().
     *
     * The same-length byte patching is idempotent: a pre-patched zip (see
     * scripts/patch-bootstrap.sh) contains no old strings anymore, so the patch
     * pass is a no-op on it and the installer works with either zip.
     */

    /** Base URL of the official termux-packages bootstrap releases. */
    private static final String BOOTSTRAP_RELEASE_BASE_URL =
        "https://github.com/termux/termux-packages/releases/download/bootstrap-";

    /** Bootstrap release tag (URL-encoded) for package variant "apt-android-7". */
    private static final String BOOTSTRAP_VERSION_APT_ANDROID_7 = "2026.02.12-r1%2Bapt.android-7";
    /** Bootstrap release tag for package variant "apt-android-5". */
    private static final String BOOTSTRAP_VERSION_APT_ANDROID_5 = "2022.04.28-r6+apt-android-5";

    // SHA-256 checksums of the stock bootstrap zips, verified 2026-11-28 against the
    // live release assets and against upstream termux-app master app/build.gradle.
    // NOTE: the apt-android-7 checksums that used to live in app/build.gradle were
    // stale (the release assets were rebuilt after they were written) and the
    // verification there was commented out, so they never matched. Do not copy
    // checksums from anywhere without re-verifying them against a fresh download.
    private static final String BOOTSTRAP_SHA256_AARCH64_APT_ANDROID_7 = "ea2aeba8819e517db711f8c32369e89e7c52cee73e07930ff91185e1ab93f4f3";
    private static final String BOOTSTRAP_SHA256_ARM_APT_ANDROID_7 = "a38f4d3b2f735f83be2bf54eff463e86dc32a3e2f9f861c1557c4378d249c018";
    private static final String BOOTSTRAP_SHA256_I686_APT_ANDROID_7 = "f5bc0b025b9f3b420b5fcaeefc064f888f5f22a0d6fd7090f4aac0c33eb3555b";
    private static final String BOOTSTRAP_SHA256_X86_64_APT_ANDROID_7 = "b7fd0f2e3a4de534be3144f9f91acc768630fc463eaf134ab2e64c545e834f7a";
    private static final String BOOTSTRAP_SHA256_AARCH64_APT_ANDROID_5 = "913609d439415c828c5640be1b0561467e539cb1c7080662decaaca2fb4820e7";
    private static final String BOOTSTRAP_SHA256_ARM_APT_ANDROID_5 = "26bfb45304c946170db69108e5eb6e3641aad751406ce106c80df80cad2eccf8";
    private static final String BOOTSTRAP_SHA256_I686_APT_ANDROID_5 = "46dcfeb5eef67ba765498db9fe4c50dc4690805139aa0dd141a9d8ee0693cd27";
    private static final String BOOTSTRAP_SHA256_X86_64_APT_ANDROID_5 = "615b590679ee6cd885b7fd2ff9473c845e920f9b422f790bb158c63fe42b8481";

    /** Old $PREFIX baked into the stock bootstrap (31 chars). */
    private static final byte[] OLD_PREFIX_USR_BYTES = "/data/data/com.termux/files/usr".getBytes(StandardCharsets.UTF_8);
    /** New $PREFIX: app data dir + trailing slash (31 chars, same length). */
    private static final byte[] NEW_PREFIX_USR_BYTES = "/data/data/com.ghostnex.termux/".getBytes(StandardCharsets.UTF_8);
    /** Old $HOME baked into the stock bootstrap (32 chars). */
    private static final byte[] OLD_PREFIX_HOME_BYTES = "/data/data/com.termux/files/home".getBytes(StandardCharsets.UTF_8);
    /** New $HOME: app data dir + "/h" (32 chars, same length), "h" symlinks to "files/home". */
    private static final byte[] NEW_PREFIX_HOME_BYTES = "/data/data/com.ghostnex.termux/h".getBytes(StandardCharsets.UTF_8);

    /** Staging dir for the bootstrap install, inside the app data dir. */
    private static final String BOOTSTRAP_STAGING_DIR_NAME = ".bootstrap-staging";
    /** Top-level entries of the bootstrap zip that install at the app data dir root. */
    private static final String[] BOOTSTRAP_TOP_LEVEL_DIRS = {"bin", "etc", "include", "libexec", "share", "tmp", "var"};
    /** Where the bootstrap lib/ tree lives (real dir under files/), since <data>/lib is owned by Android. */
    private static final String BOOTSTRAP_LIB_DIR_NAME = "bootstrap-lib";

    private static final int BOOTSTRAP_CONNECT_TIMEOUT_MS = 30000;
    private static final int BOOTSTRAP_READ_TIMEOUT_MS = 120000;

    private static final String DEMO_SHELL_SCRIPT =
        "#!/system/bin/sh\n" +
        "clear\n" +
        "echo ''\n" +
        "echo '  ╔══════════════════════════════════════════╗'\n" +
        "echo '  ║      GhostNex Termux — Test / Coexist Mode     ║'\n" +
        "echo '  ║  Settings, toolbar & UI are fully live.  ║'\n" +
        "echo '  ║  Shell commands are disabled here.       ║'\n" +
        "echo '  ╚══════════════════════════════════════════╝'\n" +
        "echo ''\n" +
        "while true; do\n" +
        "  printf '$ '\n" +
        "  read line\n" +
        "  [ -n \"$line\" ] && echo \"[test-mode] $line\"\n" +
        "done\n";

    /** Performs bootstrap setup if necessary. */
    static void setupBootstrapIfNeeded(final Activity activity, final Runnable whenDone) {
        // Demo/coexist build: skip the real bootstrap. Write a fake interactive shell to the
        // demo package's own files dir (the only dir we can write to) and proceed.
        if (BuildConfig.IS_DEMO) {
            new Thread() {
                @Override
                public void run() {
                    try {
                        File binDir = new File(activity.getFilesDir(), "bin");
                        binDir.mkdirs();
                        File fakeShell = new File(binDir, "bash");
                        try (FileOutputStream fos = new FileOutputStream(fakeShell)) {
                            fos.write(DEMO_SHELL_SCRIPT.getBytes(StandardCharsets.UTF_8));
                        }
                        Os.chmod(fakeShell.getAbsolutePath(), 0755);
                    } catch (Exception e) {
                        Logger.logError(LOG_TAG, "Demo shell setup failed: " + e.getMessage());
                    }
                    activity.runOnUiThread(whenDone);
                }
            }.start();
            return;
        }

        String bootstrapErrorMessage;
        Error filesDirectoryAccessibleError;

        // This will also call Context.getFilesDir(), which should ensure that termux files directory
        // is created if it does not already exist
        filesDirectoryAccessibleError = TermuxFileUtils.isTermuxFilesDirectoryAccessible(activity, true, true);
        boolean isFilesDirectoryAccessible = filesDirectoryAccessibleError == null;

        // Termux can only be run as the primary user (device owner) since only that
        // account has the expected file system paths. Verify that:
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !PackageUtils.isCurrentUserThePrimaryUser(activity)) {
            bootstrapErrorMessage = activity.getString(R.string.bootstrap_error_not_primary_user_message,
                MarkdownUtils.getMarkdownCodeForString(TERMUX_PREFIX_DIR_PATH, false));
            Logger.logError(LOG_TAG, "isFilesDirectoryAccessible: " + isFilesDirectoryAccessible);
            Logger.logError(LOG_TAG, bootstrapErrorMessage);
            sendBootstrapCrashReportNotification(activity, bootstrapErrorMessage);
            MessageDialogUtils.exitAppWithErrorMessage(activity,
                activity.getString(R.string.bootstrap_error_title),
                bootstrapErrorMessage);
            return;
        }

        if (!isFilesDirectoryAccessible) {
            bootstrapErrorMessage = Error.getMinimalErrorString(filesDirectoryAccessibleError);
            //noinspection SdCardPath
            if (PackageUtils.isAppInstalledOnExternalStorage(activity) &&
                !TermuxConstants.TERMUX_FILES_DIR_PATH.equals(activity.getFilesDir().getAbsolutePath().replaceAll("^/data/user/0/", "/data/data/"))) {
                bootstrapErrorMessage += "\n\n" + activity.getString(R.string.bootstrap_error_installed_on_portable_sd,
                    MarkdownUtils.getMarkdownCodeForString(TERMUX_PREFIX_DIR_PATH, false));
            }

            Logger.logError(LOG_TAG, bootstrapErrorMessage);
            sendBootstrapCrashReportNotification(activity, bootstrapErrorMessage);
            MessageDialogUtils.showMessage(activity,
                activity.getString(R.string.bootstrap_error_title),
                bootstrapErrorMessage, null);
            return;
        }

        // If a GhostNex bootstrap is already installed ($PREFIX is our symlink to the
        // app data dir and the sentinel files exist), app updates may have restored
        // the system "<data>/lib" symlink, so repair our symlinks and be done.
        // Note: TermuxFileUtils.isTermuxPrefixDirectoryEmpty() must not be used here:
        // it treats a symlink as "not a directory", and $PREFIX is a symlink now.
        if (isGhostNexBootstrapInstalled()) {
            repairBootstrapSymlinks();
            String layoutError = verifyBootstrapLayout();
            if (layoutError == null) {
                whenDone.run();
                return;
            }
            Logger.logError(LOG_TAG, "Installed bootstrap failed layout verification (" + layoutError + "). Reinstalling from scratch.");
        } else if (FileUtils.fileExists(TERMUX_PREFIX_DIR_PATH, false)) {
            Logger.logInfo(LOG_TAG, "The termux prefix directory \"" + TERMUX_PREFIX_DIR_PATH + "\" exists but is not a complete GhostNex bootstrap install (old embedded install or interrupted install). It will be replaced.");
        }

        final GhostNexBootstrapProgressDialog progress = new GhostNexBootstrapProgressDialog(activity);
        progress.setMessage(activity.getString(R.string.bootstrap_installer_body));
        progress.setIndeterminate(false);
        progress.setMax(100);
        progress.setProgress(0);
        progress.setCancelable(false);
        progress.show();
        new Thread() {
            @Override
            public void run() {
                // Temp bootstrap zip downloaded in this run; deleted on success or failure.
                File downloadedZipFile = null;
                try {
                    Logger.logInfo(LOG_TAG, "Installing " + TermuxConstants.TERMUX_APP_NAME + " bootstrap packages.");

                    Error error;

                    // (1) Resolve the download URL + checksum for this device and variant.
                    // No internet is needed before this point; a failure below is
                    // reported with a clear message and a retry button.
                    Pair<String, String> downloadInfo = getBootstrapDownloadInfo();
                    String bootstrapArch = getBootstrapArch();
                    Logger.logInfo(LOG_TAG, "Bootstrap download: arch=" + bootstrapArch + ", variant=" + BuildConfig.TERMUX_PACKAGE_VARIANT + ", url=" + downloadInfo.first);

                    // (2) Remove any leftover from a previous interrupted install. This only
                    // deletes bootstrap-owned paths, never the app's own data (shared_prefs,
                    // databases, files/home, ...) and never $PREFIX itself.
                    error = cleanupPreviousBootstrapInstall();
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    // The files/ dir must exist before we create files/usr (symlink) and
                    // files/bootstrap-lib in it. Do NOT call
                    // TermuxFileUtils.isTermuxPrefixDirectoryAccessible() here: it would
                    // create files/usr as a real directory, but it must be a symlink.
                    error = FileUtils.createDirectoryFile(TermuxConstants.TERMUX_FILES_DIR_PATH);
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    // (3) Download the stock bootstrap zip to a temp file, with determinate
                    // progress and SHA-256 verification. The zip is never held in memory.
                    downloadedZipFile = downloadBootstrapZip(activity, progress, whenDone, downloadInfo.first, downloadInfo.second, bootstrapArch);
                    if (downloadedZipFile == null) {
                        // downloadBootstrapZip() already showed the error dialog.
                        return;
                    }

                    setProgressIndeterminate(activity, progress, true);

                    // (4) Extract the zip into the staging dir under the app data dir.
                    File stagingDir = new File(TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR_PATH, BOOTSTRAP_STAGING_DIR_NAME);
                    error = ensureDirectoryExists(stagingDir);
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    Logger.logInfo(LOG_TAG, "Extracting bootstrap zip to staging directory \"" + stagingDir.getAbsolutePath() + "\".");

                    final byte[] buffer = new byte[8096];
                    final List<Pair<String, String>> symlinks = new ArrayList<>(50);

                    try (ZipInputStream zipInput = new ZipInputStream(new BufferedInputStream(new FileInputStream(downloadedZipFile)))) {
                        ZipEntry zipEntry;
                        while ((zipEntry = zipInput.getNextEntry()) != null) {
                            String zipEntryName = zipEntry.getName();
                            // Zip-slip guard: the official bootstrap zip only contains
                            // relative entries, but never trust an archive blindly.
                            if (zipEntryName.contains("..") || zipEntryName.startsWith("/")) {
                                throw new RuntimeException("Unsafe zip entry name: " + zipEntryName);
                            }
                            if (zipEntryName.equals("SYMLINKS.txt")) {
                                // Remember the symlinks; they are created only after the
                                // staging tree has been patched (step 5) and moved (step 6).
                                // The link targets are patched here already (same replacement
                                // as patchBootstrapTree() applies to the file copy in step 5),
                                // since the in-memory list is what step 8 uses.
                                BufferedReader symlinksReader = new BufferedReader(new InputStreamReader(zipInput));
                                String line;
                                while ((line = symlinksReader.readLine()) != null) {
                                    String[] parts = line.split("←");
                                    if (parts.length != 2)
                                        throw new RuntimeException("Malformed symlink line: " + line);
                                    symlinks.add(Pair.create(patchPrefixString(parts[0]), parts[1]));
                                }
                            } else {
                                File targetFile = new File(stagingDir, zipEntryName);
                                boolean isDirectory = zipEntry.isDirectory();

                                error = ensureDirectoryExists(isDirectory ? targetFile : targetFile.getParentFile());
                                if (error != null) {
                                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                                    return;
                                }

                                if (!isDirectory) {
                                    try (FileOutputStream outStream = new FileOutputStream(targetFile)) {
                                        int readBytes;
                                        while ((readBytes = zipInput.read(buffer)) != -1)
                                            outStream.write(buffer, 0, readBytes);
                                    }
                                    if (zipEntryName.startsWith("bin/") || zipEntryName.startsWith("libexec/") ||
                                        zipEntryName.startsWith("usr/bin/") || zipEntryName.startsWith("usr/libexec/") ||
                                        zipEntryName.startsWith("lib/apt/apt-helper") || zipEntryName.startsWith("lib/apt/methods")) {
                                        //noinspection OctalInteger
                                        Os.chmod(targetFile.getAbsolutePath(), 0700);
                                    }
                                }
                            }
                        }
                    }

                    if (symlinks.isEmpty())
                        throw new RuntimeException("No SYMLINKS.txt encountered");

                    // The downloaded zip is no longer needed once extracted.
                    if (!downloadedZipFile.delete())
                        Logger.logInfo(LOG_TAG, "Failed to delete temporary bootstrap zip \"" + downloadedZipFile.getAbsolutePath() + "\".");
                    downloadedZipFile = null;

                    // (5) Patch the baked-in old prefix/home paths in every extracted file
                    // (same-length byte replacement, see constants above). This also patches
                    // SYMLINKS.txt, whose absolute link targets point at the old prefix.
                    int patchedFileCount = patchBootstrapTree(stagingDir);
                    Logger.logInfo(LOG_TAG, "Patched old prefix paths in " + patchedFileCount + " bootstrap files.");

                    // (6) Move the staging tree into place at the app data dir root.
                    moveStagingBootstrapIntoPlace(stagingDir);

                    // (7) Create the symlinks that make the layout work (see constants comment):
                    // files/usr -> ".." (so $PREFIX resolves to the app data dir root),
                    // <data>/h -> "files/home" (patched $HOME).
                    // (<data>/lib -> "files/bootstrap-lib" was created in step 6 if needed.)
                    File appDataDir = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR;
                    createSymlinkIfMissing("..", new File(TermuxConstants.TERMUX_FILES_DIR, "usr").getAbsolutePath());
                    createSymlinkIfMissing("files/home", new File(appDataDir, "h").getAbsolutePath());

                    // (8) Create the symlinks listed in SYMLINKS.txt (their absolute
                    // targets were patched when the file was read in step 4).
                    // Link locations are relative to the app data dir root, which
                    // is the patched $PREFIX.
                    // NOTE: the link paths in SYMLINKS.txt start with "./" (e.g.
                    // "./lib/libreadline.so"), and 50 of them live under ./lib/,
                    // whose parent is the "<data>/lib" symlink (created in step 6,
                    // pointing at "files/bootstrap-lib"). FileUtils.createDirectoryFile()
                    // does NOT follow symlinks, so validating the lexical parent
                    // ("<data>/./lib") fails with error 154 ("Non-directory file
                    // found") and the install aborts before creating the lib
                    // symlinks — including libreadline.so.8, so bash cannot start.
                    // Canonicalize the link path first: this resolves "./" and
                    // follows the layout symlinks to the real directory
                    // (files/bootstrap-lib), so the parent-dir check sees a real
                    // directory. The symlink is then created at the canonical
                    // path, which names the same file the lexical path would
                    // resolve to. The "<data>/lib" symlink itself is kept: $PREFIX/lib
                    // holds more than .so files (dpkg, apt, terminfo, pkgconfig,
                    // locale, ...), which the userspace accesses by path, and the
                    // failsafe shell relies on RUNPATH through it.
                    String canonicalAppDataDirPath = appDataDir.getCanonicalPath();
                    for (Pair<String, String> symlink : symlinks) {
                        File linkFile = new File(appDataDir, symlink.second).getCanonicalFile();
                        String linkPath = linkFile.getAbsolutePath();

                        // Safety: the canonical link must stay inside the app data
                        // dir. If a layout symlink pointed elsewhere, fail loudly
                        // instead of writing a link outside our data dir.
                        if (!linkPath.startsWith(canonicalAppDataDirPath + File.separator))
                            throw new RuntimeException("Symlink \"" + symlink.second + "\" resolves outside the app data directory: \"" + linkPath + "\"");

                        error = ensureDirectoryExists(linkFile.getParentFile());
                        if (error != null) {
                            showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                            return;
                        }

                        Os.symlink(symlink.first, linkPath);
                    }

                    Logger.logInfo(LOG_TAG, "Bootstrap packages installed successfully.");

                    // Recreate env file since termux prefix was (re)installed
                    TermuxShellEnvironment.writeEnvironmentToFile(activity);

                    // Step 9: Extract bundled zsh plugins + write .zshrc
                    installZshPlugins(activity);

                    // Step 10: verify the layout actually resolves before launching a
                    // shell. A layout that passes the sentinel checks can still leave
                    // bash unable to load (v1.0.0: libreadline.so.8 not found), so
                    // repair once and re-verify; if it still fails, report a clear
                    // error with retry instead of starting a broken shell.
                    String layoutError = verifyBootstrapLayout();
                    if (layoutError != null) {
                        repairBootstrapSymlinks();
                        layoutError = verifyBootstrapLayout();
                        if (layoutError != null)
                            throw new RuntimeException("Bootstrap installed but layout verification failed: " + layoutError);
                    }

                    activity.runOnUiThread(whenDone);

                } catch (final Exception e) {
                    showBootstrapErrorDialog(activity, whenDone, Logger.getStackTracesMarkdownString(null, Logger.getStackTracesStringArray(e)));

                } finally {
                    if (downloadedZipFile != null && downloadedZipFile.exists())
                        downloadedZipFile.delete();
                    activity.runOnUiThread(() -> {
                        try {
                            progress.dismiss();
                        } catch (RuntimeException e) {
                            // Activity already dismissed - ignore.
                        }
                    });
                }
            }
        }.start();
    }

    public static void showBootstrapErrorDialog(Activity activity, Runnable whenDone, String message) {
        Logger.logErrorExtended(LOG_TAG, "Bootstrap Error:\n" + message);

        // Send a notification with the exception so that the user knows why bootstrap setup failed
        sendBootstrapCrashReportNotification(activity, message);

        activity.runOnUiThread(() -> {
            try {
                androidx.appcompat.app.AlertDialog errorDialog =
                    GhostNexDialogs.materialBuilder(activity).setTitle(R.string.bootstrap_error_title).setMessage(R.string.bootstrap_error_body)
                    .setNegativeButton(R.string.bootstrap_error_abort, (dialog, which) -> {
                        dialog.dismiss();
                        activity.finish();
                    })
                    .setPositiveButton(R.string.bootstrap_error_try_again, (dialog, which) -> {
                        dialog.dismiss();
                        // Remove only the $PREFIX symlink (or an old real dir), never
                        // the app data dir it points to. setupBootstrapIfNeeded()
                        // cleans up the rest of a partial install itself.
                        deleteBootstrapPath("termux prefix directory", TERMUX_PREFIX_DIR_PATH);
                        TermuxInstaller.setupBootstrapIfNeeded(activity, whenDone);
                    }).show();
                // A custom (non-preset) accent has no static overlay: tint
                // the buttons with the exact color now that they exist.
                GhostNexDialogs.tintButtons(errorDialog, activity);
            } catch (WindowManager.BadTokenException e1) {
                // Activity already dismissed - ignore.
            }
        });
    }

    private static void sendBootstrapCrashReportNotification(Activity activity, String message) {
        final String title = TermuxConstants.TERMUX_APP_NAME + " Bootstrap Error";

        // Add info of all install Termux plugin apps as well since their target sdk or installation
        // on external/portable sd card can affect Termux app files directory access or exec.
        TermuxCrashUtils.sendCrashReportNotification(activity, LOG_TAG,
            title, null, "## " + title + "\n\n" + message + "\n\n" +
                TermuxUtils.getTermuxDebugMarkdownString(activity),
            true, false, TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES, true);
    }

    static void setupStorageSymlinks(final Context context) {
        final String LOG_TAG = "termux-storage";
        final String title = TermuxConstants.TERMUX_APP_NAME + " Setup Storage Error";

        Logger.logInfo(LOG_TAG, "Setting up storage symlinks.");

        new Thread() {
            public void run() {
                try {
                    Error error;
                    File storageDir = TermuxConstants.TERMUX_STORAGE_HOME_DIR;

                    error = FileUtils.clearDirectory("~/storage", storageDir.getAbsolutePath());
                    if (error != null) {
                        Logger.logErrorAndShowToast(context, LOG_TAG, error.getMessage());
                        Logger.logErrorExtended(LOG_TAG, "Setup Storage Error\n" + error.toString());
                        TermuxCrashUtils.sendCrashReportNotification(context, LOG_TAG, title, null,
                            "## " + title + "\n\n" + Error.getErrorMarkdownString(error),
                            true, false, TermuxUtils.AppInfoMode.TERMUX_PACKAGE, true);
                        return;
                    }

                    // Symlink targets are the stable public-directory paths. Environment
                    // .getExternalStoragePublicDirectory() is deprecated since API 29 but
                    // still returns the same paths; it is kept because the symlinks must
                    // point at the real shared-storage locations. On API 30+ this only
                    // works once MANAGE_EXTERNAL_STORAGE ("all files access") is granted,
                    // which requestStoragePermission() ensures before calling this method.
                    Logger.logInfo(LOG_TAG, "Setting up storage symlinks at ~/storage/shared, ~/storage/downloads, ~/storage/dcim, ~/storage/pictures, ~/storage/music and ~/storage/movies for directories in \"" + Environment.getExternalStorageDirectory().getAbsolutePath() + "\".");

                    // Get primary storage root "/storage/emulated/0" symlink
                    File sharedDir = Environment.getExternalStorageDirectory();
                    Os.symlink(sharedDir.getAbsolutePath(), new File(storageDir, "shared").getAbsolutePath());

                    File documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
                    Os.symlink(documentsDir.getAbsolutePath(), new File(storageDir, "documents").getAbsolutePath());

                    File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    Os.symlink(downloadsDir.getAbsolutePath(), new File(storageDir, "downloads").getAbsolutePath());

                    File dcimDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM);
                    Os.symlink(dcimDir.getAbsolutePath(), new File(storageDir, "dcim").getAbsolutePath());

                    File picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
                    Os.symlink(picturesDir.getAbsolutePath(), new File(storageDir, "pictures").getAbsolutePath());

                    File musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC);
                    Os.symlink(musicDir.getAbsolutePath(), new File(storageDir, "music").getAbsolutePath());

                    File moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
                    Os.symlink(moviesDir.getAbsolutePath(), new File(storageDir, "movies").getAbsolutePath());

                    File podcastsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PODCASTS);
                    Os.symlink(podcastsDir.getAbsolutePath(), new File(storageDir, "podcasts").getAbsolutePath());

                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        File audiobooksDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS);
                        Os.symlink(audiobooksDir.getAbsolutePath(), new File(storageDir, "audiobooks").getAbsolutePath());
                    }

                    // Dir 0 should ideally be for primary storage
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/core/java/android/app/ContextImpl.java;l=818
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/core/java/android/os/Environment.java;l=219
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/core/java/android/os/Environment.java;l=181
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/services/core/java/com/android/server/StorageManagerService.java;l=3796
                    // https://cs.android.com/android/platform/superproject/+/android-7.0.0_r36:frameworks/base/services/core/java/com/android/server/MountService.java;l=3053

                    // Create "Android/data/com.ghostnex.termux" symlinks
                    File[] dirs = context.getExternalFilesDirs(null);
                    if (dirs != null && dirs.length > 0) {
                        for (int i = 0; i < dirs.length; i++) {
                            File dir = dirs[i];
                            if (dir == null) continue;
                            String symlinkName = "external-" + i;
                            Logger.logInfo(LOG_TAG, "Setting up storage symlinks at ~/storage/" + symlinkName + " for \"" + dir.getAbsolutePath() + "\".");
                            Os.symlink(dir.getAbsolutePath(), new File(storageDir, symlinkName).getAbsolutePath());
                        }
                    }

                    // Create "Android/media/com.ghostnex.termux" symlinks
                    dirs = context.getExternalMediaDirs();
                    if (dirs != null && dirs.length > 0) {
                        for (int i = 0; i < dirs.length; i++) {
                            File dir = dirs[i];
                            if (dir == null) continue;
                            String symlinkName = "media-" + i;
                            Logger.logInfo(LOG_TAG, "Setting up storage symlinks at ~/storage/" + symlinkName + " for \"" + dir.getAbsolutePath() + "\".");
                            Os.symlink(dir.getAbsolutePath(), new File(storageDir, symlinkName).getAbsolutePath());
                        }
                    }

                    Logger.logInfo(LOG_TAG, "Storage symlinks created successfully.");
                } catch (Exception e) {
                    Logger.logErrorAndShowToast(context, LOG_TAG, e.getMessage());
                    Logger.logStackTraceWithMessage(LOG_TAG, "Setup Storage Error: Error setting up link", e);
                    TermuxCrashUtils.sendCrashReportNotification(context, LOG_TAG, title, null,
                        "## " + title + "\n\n" + Logger.getStackTracesMarkdownString(null, Logger.getStackTracesStringArray(e)),
                        true, false, TermuxUtils.AppInfoMode.TERMUX_PACKAGE, true);
                }
            }
        }.start();
    }

    // Source lines written into .zshrc — used as stable markers for enable/disable
    private static final String AUTOSUGGESTIONS_LINE =
        "source ~/.zsh/plugins/zsh-autosuggestions/zsh-autosuggestions.zsh";
    private static final String SYNTAX_HL_LINE =
        "source ~/.zsh/plugins/zsh-syntax-highlighting/zsh-syntax-highlighting.zsh";

    public static void installZshPlugins(Context context) {
        File pluginsDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".zsh/plugins");
        if (!pluginsDir.exists()) pluginsDir.mkdirs();

        Logger.logInfo(LOG_TAG, "Extracting bundled zsh plugins...");
        try (ZipInputStream zip = new ZipInputStream(context.getAssets().open("zsh-plugins.zip"))) {
            ZipEntry entry;
            byte[] buf = new byte[8096];
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                // Strip "zsh-plugins/" prefix → files land in ~/.zsh/plugins/
                if (name.startsWith("zsh-plugins/")) name = name.substring("zsh-plugins/".length());
                if (name.isEmpty()) continue;
                File target = new File(pluginsDir, name);
                if (entry.isDirectory()) {
                    target.mkdirs();
                } else {
                    target.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(target)) {
                        int n;
                        while ((n = zip.read(buf)) != -1) fos.write(buf, 0, n);
                    }
                }
            }
            Logger.logInfo(LOG_TAG, "Zsh plugins extracted successfully.");
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to extract zsh plugins: " + e.getMessage());
        }

        ensureZshrcAndShell(context);
    }

    private static void ensureZshrcAndShell(Context context) {
        File zshrc = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".zshrc");

        if (zshrc.exists()) {
            // If .zshrc still references OMZ, back it up and regenerate cleanly.
            try {
                String existing = new String(java.nio.file.Files.readAllBytes(zshrc.toPath()), StandardCharsets.UTF_8);
                if (existing.contains("oh-my-zsh")) {
                    java.nio.file.Files.copy(zshrc.toPath(),
                        new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".zshrc.omz.bak").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    writeNewZshrc(context, zshrc);
                }
            } catch (Exception e) {
                Logger.logError(LOG_TAG, "Failed to migrate .zshrc: " + e.getMessage());
            }
        } else {
            writeNewZshrc(context, zshrc);
        }

        // Set zsh as default shell via ~/.termux/shell symlink.
        try {
            File termuxDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".termux");
            if (!termuxDir.exists()) termuxDir.mkdirs();
            File shellLink = new File(termuxDir, "shell");
            File zshBin = new File(TERMUX_PREFIX_DIR_PATH, "bin/zsh");
            if (zshBin.exists() && !shellLink.exists()) {
                Os.symlink(zshBin.getAbsolutePath(), shellLink.getAbsolutePath());
                Logger.logInfo(LOG_TAG, "Set zsh as default shell via ~/.termux/shell.");
            }
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to set zsh as default shell: " + e.getMessage());
        }
    }

    private static void writeNewZshrc(Context context, File zshrc) {
        StringBuilder sb = new StringBuilder("# Generated by GhostNex Termux\n");
        if (NewTermuxSettings.isZshPluginsEnabled(context)) {
            sb.append(AUTOSUGGESTIONS_LINE).append("\n");
            // PowerShell-inspired syntax highlight styles (must be set before sourcing the plugin)
            sb.append("# Syntax highlight styles — PowerShell-inspired\n");
            sb.append("typeset -A ZSH_HIGHLIGHT_STYLES\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[command]='fg=green,bold'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[alias]='fg=green,bold'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[builtin]='fg=blue,bold'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[function]='fg=green'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[precommand]='fg=cyan,bold'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[single-hyphen-option]='fg=cyan'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[double-hyphen-option]='fg=cyan'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[path]='fg=blue'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[globbing]='fg=magenta'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[single-quoted-argument]='fg=yellow'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[double-quoted-argument]='fg=yellow'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[assign]='fg=cyan'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[comment]='fg=8'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[unknown-token]='fg=red,bold'\n");
            sb.append("ZSH_HIGHLIGHT_STYLES[default]='fg=white'\n");
            sb.append("# zsh-syntax-highlighting must be sourced last\n")
              .append(SYNTAX_HL_LINE).append("\n");
        }
        try (FileOutputStream fos = new FileOutputStream(zshrc)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to write .zshrc: " + e.getMessage());
        }
    }

    public static void setZshPlugins(Context context, boolean enable) {
        toggleZshrcSourceLine(context, AUTOSUGGESTIONS_LINE, enable);
        toggleZshrcSourceLine(context, SYNTAX_HL_LINE, enable);
    }

    private static void toggleZshrcSourceLine(Context context, String line, boolean enable) {
        File zshrc = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".zshrc");
        if (!zshrc.exists()) {
            ensureZshrcAndShell(context);
            return;
        }
        try {
            String content = new String(java.nio.file.Files.readAllBytes(zshrc.toPath()), StandardCharsets.UTF_8);
            content = content.replace(line + "\n", "").replace(line, "").stripTrailing();
            if (enable) content = content + "\n" + line + "\n";
            else        content = content + "\n";
            java.nio.file.Files.write(zshrc.toPath(), content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to update .zshrc: " + e.getMessage());
        }
    }

    private static Error ensureDirectoryExists(File directory) {
        return FileUtils.createDirectoryFile(directory.getAbsolutePath());
    }

    /**
     * Returns the bootstrap zip name for this device, e.g. "aarch64", or {@code null}
     * if no supported ABI was found.
     */
    private static String getBootstrapArch() {
        for (String abi : Build.SUPPORTED_ABIS) {
            switch (abi) {
                case "arm64-v8a":
                    return "aarch64";
                case "armeabi-v7a":
                case "armeabi":
                    return "arm";
                case "x86_64":
                    return "x86_64";
                case "x86":
                    return "i686";
                default:
                    break;
            }
        }
        return null;
    }

    /**
     * Returns the (download URL, expected SHA-256) of the stock bootstrap zip for
     * this device and for {@link BuildConfig#TERMUX_PACKAGE_VARIANT}.
     * Throws a {@link RuntimeException} with a clear message if the architecture or
     * the variant is not supported.
     */
    private static Pair<String, String> getBootstrapDownloadInfo() {
        String arch = getBootstrapArch();
        if (arch == null) {
            StringBuilder abis = new StringBuilder();
            for (String abi : Build.SUPPORTED_ABIS) {
                if (abis.length() > 0) abis.append(", ");
                abis.append(abi);
            }
            throw new RuntimeException("Unsupported device architecture (SUPPORTED_ABIS: " + abis + "). GhostNex Termux only provides bootstraps for arm64-v8a, armeabi-v7a, x86_64 and x86.");
        }

        String variant = BuildConfig.TERMUX_PACKAGE_VARIANT;
        String version;
        String expectedChecksum;
        if ("apt-android-7".equals(variant)) {
            version = BOOTSTRAP_VERSION_APT_ANDROID_7;
            switch (arch) {
                case "aarch64": expectedChecksum = BOOTSTRAP_SHA256_AARCH64_APT_ANDROID_7; break;
                case "arm": expectedChecksum = BOOTSTRAP_SHA256_ARM_APT_ANDROID_7; break;
                case "i686": expectedChecksum = BOOTSTRAP_SHA256_I686_APT_ANDROID_7; break;
                case "x86_64": expectedChecksum = BOOTSTRAP_SHA256_X86_64_APT_ANDROID_7; break;
                default: throw new RuntimeException("Unsupported bootstrap architecture: " + arch);
            }
        } else if ("apt-android-5".equals(variant)) {
            version = BOOTSTRAP_VERSION_APT_ANDROID_5;
            switch (arch) {
                case "aarch64": expectedChecksum = BOOTSTRAP_SHA256_AARCH64_APT_ANDROID_5; break;
                case "arm": expectedChecksum = BOOTSTRAP_SHA256_ARM_APT_ANDROID_5; break;
                case "i686": expectedChecksum = BOOTSTRAP_SHA256_I686_APT_ANDROID_5; break;
                case "x86_64": expectedChecksum = BOOTSTRAP_SHA256_X86_64_APT_ANDROID_5; break;
                default: throw new RuntimeException("Unsupported bootstrap architecture: " + arch);
            }
        } else {
            throw new RuntimeException("Unsupported TERMUX_PACKAGE_VARIANT \"" + variant + "\"");
        }

        return Pair.create(BOOTSTRAP_RELEASE_BASE_URL + version + "/bootstrap-" + arch + ".zip", expectedChecksum);
    }

    /**
     * Downloads the bootstrap zip to the app cache dir with determinate progress
     * and verifies its SHA-256 while streaming (the zip is never held in memory).
     * Returns the downloaded file, or {@code null} after showing an error dialog
     * (with retry) if the download or the verification failed.
     */
    private static File downloadBootstrapZip(Activity activity, GhostNexBootstrapProgressDialog progress, Runnable whenDone,
                                             String url, String expectedChecksum, String arch) {
        File tempFile = new File(activity.getCacheDir(), "bootstrap-" + arch + ".zip");
        if (tempFile.exists()) tempFile.delete();
        HttpURLConnection connection = null;
        try {
            Logger.logInfo(LOG_TAG, "Downloading bootstrap from " + url);
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(BOOTSTRAP_CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(BOOTSTRAP_READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "GhostNex-Termux");
            connection.connect();
            int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK)
                throw new IOException("Server returned HTTP " + responseCode + " for " + url);

            // getContentLength() (int) instead of getContentLengthLong(): the
            // latter needs API 24 and minSdk is 21; ~30 MB fits in an int.
            long totalBytes = connection.getContentLength();
            if (totalBytes <= 0)
                setProgressIndeterminate(activity, progress, true);

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long downloadedBytes = 0;
            int lastPostedPercent = -1;
            long lastPostedTime = 0;
            byte[] buffer = new byte[8192];
            try (DigestInputStream in = new DigestInputStream(connection.getInputStream(), digest);
                 FileOutputStream out = new FileOutputStream(tempFile)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    downloadedBytes += read;
                    if (totalBytes > 0) {
                        int percent = (int) (downloadedBytes * 100 / totalBytes);
                        long now = System.currentTimeMillis();
                        if (percent != lastPostedPercent && now - lastPostedTime > 150) {
                            lastPostedPercent = percent;
                            lastPostedTime = now;
                            setProgressDeterminate(activity, progress, percent);
                        }
                    }
                }
            }
            if (totalBytes > 0 && downloadedBytes != totalBytes)
                throw new IOException("Incomplete download: received " + downloadedBytes + " of " + totalBytes + " bytes");

            String actualChecksum = toHexString(digest.digest());
            if (!actualChecksum.equalsIgnoreCase(expectedChecksum))
                throw new IOException("SHA-256 checksum mismatch for the downloaded bootstrap (expected " + expectedChecksum + ", got " + actualChecksum + "). The download may be corrupt or the release may have been rebuilt; please try again.");

            setProgressDeterminate(activity, progress, 100);
            Logger.logInfo(LOG_TAG, "Bootstrap downloaded (" + downloadedBytes + " bytes) and SHA-256 verified.");
            return tempFile;
        } catch (Exception e) {
            if (tempFile.exists()) tempFile.delete();
            String message = "Failed to download the bootstrap packages from:\n" + url +
                "\n\n" + e.toString() +
                "\n\nCheck your internet connection and try again. The bootstrap (~30 MB) is downloaded once, on first run.";
            showBootstrapErrorDialog(activity, whenDone, message);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String toHexString(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static void setProgressDeterminate(final Activity activity, final GhostNexBootstrapProgressDialog progress, final int percent) {
        activity.runOnUiThread(() -> {
            try {
                progress.setIndeterminate(false);
                progress.setProgress(percent);
            } catch (RuntimeException e) {
                // Activity already dismissed - ignore.
            }
        });
    }

    private static void setProgressIndeterminate(final Activity activity, final GhostNexBootstrapProgressDialog progress, final boolean indeterminate) {
        activity.runOnUiThread(() -> {
            try {
                progress.setIndeterminate(indeterminate);
            } catch (RuntimeException e) {
                // Activity already dismissed - ignore.
            }
        });
    }

    /** True when a complete GhostNex bootstrap is installed: $PREFIX is our symlink and the sentinel files exist. */
    private static boolean isGhostNexBootstrapInstalled() {
        if (!FileUtils.symlinkFileExists(TERMUX_PREFIX_DIR_PATH))
            return false;
        // Sentinel files: the shell and the bootstrap libs it needs, resolved through the
        // $PREFIX symlink (which exercises both the files/usr -> ".." symlink and the
        // <data>/lib -> files/bootstrap-lib symlink). libreadline.so.8 is checked
        // explicitly: in v1.0.0 bash failed to find it when the <data>/lib symlink did
        // not resolve, so a layout missing it must be reinstalled, not launched.
        if (!new File(TERMUX_PREFIX_DIR, "bin/bash").isFile())
            return false;
        if (!new File(TERMUX_PREFIX_DIR, "lib/libandroid-support.so").isFile())
            return false;
        if (!new File(TERMUX_PREFIX_DIR, "lib/libreadline.so.8").isFile())
            return false;
        return new File(TERMUX_PREFIX_DIR, "lib/libncursesw.so.6").isFile();
    }

    /**
     * Verifies that the shell can actually start: the shell binary and the libraries it
     * needs must resolve through the $PREFIX path (which exercises the files/usr and
     * <data>/lib symlinks), and the <data>/lib entry itself must point at the bootstrap
     * libs. Returns {@code null} when the layout is good, or an error message when it
     * is not. This catches a broken layout BEFORE a session is launched, instead of
     * leaving the user with a "CANNOT LINK EXECUTABLE ... libreadline.so.8 not found"
     * error from the linker.
     */
    private static String verifyBootstrapLayout() {
        String[] requiredPaths = {
            "bin/bash",
            "lib/libandroid-support.so",
            "lib/libreadline.so.8",
            "lib/libncursesw.so.6",
            "lib/libiconv.so"
        };
        for (String requiredPath : requiredPaths) {
            File file = new File(TERMUX_PREFIX_DIR, requiredPath);
            if (!file.isFile())
                return "Bootstrap layout is incomplete: \"" + file.getAbsolutePath() + "\" is missing. " +
                    "The bootstrap libraries could not be resolved through the install symlinks; please try installing again.";
        }
        File appDataLib = new File(TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR, "lib");
        if (FileUtils.symlinkFileExists(appDataLib.getAbsolutePath())) {
            try {
                String target = Os.readlink(appDataLib.getAbsolutePath());
                if (!("files/" + BOOTSTRAP_LIB_DIR_NAME).equals(target))
                    return "Bootstrap layout is incomplete: \"<data>/lib\" points at \"" + target + "\" instead of \"files/" + BOOTSTRAP_LIB_DIR_NAME + "\".";
            } catch (Exception e) {
                return "Bootstrap layout is incomplete: could not read \"<data>/lib\" symlink: " + e.getMessage();
            }
        } else if (FileUtils.directoryFileExists(appDataLib.getAbsolutePath(), false)) {
            if (!new File(appDataLib, "libreadline.so.8").isFile())
                return "Bootstrap layout is incomplete: \"<data>/lib\" is a real directory but does not contain libreadline.so.8.";
        } else {
            return "Bootstrap layout is incomplete: \"<data>/lib\" does not exist.";
        }
        return null;
    }

    /**
     * Best-effort repair of the bootstrap symlinks. App updates may restore the
     * system "<data>/lib" symlink, which would hide the bootstrap libs; the
     * symlinks are therefore re-checked (and fixed) on every start when a
     * bootstrap is installed. Never deletes a real directory. Failures are only
     * logged: the shell will fail loudly if the layout is broken.
     */
    private static void repairBootstrapSymlinks() {
        File appDataDir = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR;
        try {
            createSymlinkIfMissing("..", new File(TermuxConstants.TERMUX_FILES_DIR, "usr").getAbsolutePath());
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to repair $PREFIX symlink: " + e.getMessage());
        }
        try {
            File relocatedLibDir = new File(TermuxConstants.TERMUX_FILES_DIR, BOOTSTRAP_LIB_DIR_NAME);
            File appDataLib = new File(appDataDir, "lib");
            if (relocatedLibDir.isDirectory() && !FileUtils.directoryFileExists(appDataLib.getAbsolutePath(), false))
                createSymlinkIfMissing("files/" + BOOTSTRAP_LIB_DIR_NAME, appDataLib.getAbsolutePath());
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to repair <data>/lib symlink: " + e.getMessage());
        }
        try {
            createSymlinkIfMissing("files/home", new File(appDataDir, "h").getAbsolutePath());
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to repair <data>/h symlink: " + e.getMessage());
        }
    }

    /** Creates symlink {@code linkPath -> target} if no file exists there. Throws if a non-symlink file is in the way. */
    private static void createSymlinkIfMissing(String target, String linkPath) throws Exception {
        if (FileUtils.symlinkFileExists(linkPath)) {
            String existingTarget = Os.readlink(linkPath);
            if (target.equals(existingTarget)) return;
            if (!new File(linkPath).delete())
                throw new RuntimeException("Failed to remove unexpected symlink at \"" + linkPath + "\"");
        } else if (FileUtils.fileExists(linkPath, false)) {
            throw new RuntimeException("Cannot create symlink at \"" + linkPath + "\": a non-symlink file already exists there");
        }
        Os.symlink(target, linkPath);
    }

    /**
     * Removes a previous partial or old-layout bootstrap install. Only
     * bootstrap-owned paths are deleted, never the app's own data:
     * - staging dir, old usr-staging dir, SYMLINKS.txt at the app data dir root
     * - bootstrap top-level dirs at the app data dir root (bin, etc, include,
     *   libexec, share, tmp, var)
     * - files/usr (symlink or old real dir), files/bootstrap-lib
     * - {@code <data>/lib} symlink (unlinked only; if it is a real directory it is
     *   left alone and reused as the lib destination), {@code <data>/h} symlink
     * Never deletes the app data dir itself, files/, files/home, cache, etc.
     * Returns an {@link Error} on failure, {@code null} on success.
     */
    private static Error cleanupPreviousBootstrapInstall() {
        File appDataDir = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR;

        Error error = deleteBootstrapPath("bootstrap staging directory",
            new File(appDataDir, BOOTSTRAP_STAGING_DIR_NAME).getAbsolutePath());
        if (error != null) return error;

        error = deleteBootstrapPath("termux prefix staging directory", TERMUX_STAGING_PREFIX_DIR_PATH);
        if (error != null) return error;

        error = deleteBootstrapPath("bootstrap SYMLINKS.txt",
            new File(appDataDir, "SYMLINKS.txt").getAbsolutePath());
        if (error != null) return error;

        for (String dirName : BOOTSTRAP_TOP_LEVEL_DIRS) {
            error = deleteBootstrapPath("bootstrap directory \"" + dirName + "\"",
                new File(appDataDir, dirName).getAbsolutePath());
            if (error != null) return error;
        }

        error = deleteBootstrapPath("termux prefix directory", TERMUX_PREFIX_DIR_PATH);
        if (error != null) return error;

        error = deleteBootstrapPath("bootstrap lib directory",
            new File(TermuxConstants.TERMUX_FILES_DIR, BOOTSTRAP_LIB_DIR_NAME).getAbsolutePath());
        if (error != null) return error;

        // <data>/lib: unlink it only if it is a symlink (the system one, or ours
        // from a previous install). A real directory is left alone: it is reused
        // as the lib destination by moveStagingBootstrapIntoPlace().
        String appDataLibPath = new File(appDataDir, "lib").getAbsolutePath();
        if (FileUtils.symlinkFileExists(appDataLibPath)) {
            error = FileUtils.deleteSymlinkFile("app data lib symlink", appDataLibPath, true);
            if (error != null) return error;
        }

        String appDataHomeLinkPath = new File(appDataDir, "h").getAbsolutePath();
        if (FileUtils.symlinkFileExists(appDataHomeLinkPath)) {
            error = FileUtils.deleteSymlinkFile("app data home symlink", appDataHomeLinkPath, true);
            if (error != null) return error;
        }

        return null;
    }

    /** Deletes the file at {@code path} with the matching typed delete (symlink, directory or regular file). Never follows symlinks. */
    private static Error deleteBootstrapPath(String label, String path) {
        if (FileUtils.symlinkFileExists(path))
            return FileUtils.deleteSymlinkFile(label, path, true);
        if (FileUtils.directoryFileExists(path, false))
            return FileUtils.deleteDirectoryFile(label, path, true);
        if (FileUtils.fileExists(path, false))
            return FileUtils.deleteRegularFile(label, path, true);
        return null;
    }

    /**
     * String version of the {@link #patchBootstrapTree(File)} replacement: rewrites
     * the old $PREFIX/$HOME in {@code path} to the new ones. Used for SYMLINKS.txt
     * link targets, which are kept in memory while the file copy is patched on disk.
     */
    private static String patchPrefixString(String path) {
        return path
            .replace(new String(OLD_PREFIX_USR_BYTES, StandardCharsets.UTF_8), new String(NEW_PREFIX_USR_BYTES, StandardCharsets.UTF_8))
            .replace(new String(OLD_PREFIX_HOME_BYTES, StandardCharsets.UTF_8), new String(NEW_PREFIX_HOME_BYTES, StandardCharsets.UTF_8));
    }

    /**
     * Replaces all occurrences of the old $PREFIX/$HOME byte strings in every
     * regular file under {@code dir}. Returns the number of files changed.
     * The replacement strings have exactly the same length as the originals, so
     * ELF offsets and string tables are not disturbed.
     */
    private static int patchBootstrapTree(File dir) throws IOException {
        int patchedFileCount = 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        for (File child : children) {
            if (child.isDirectory()) {
                patchedFileCount += patchBootstrapTree(child);
            } else if (child.isFile()) {
                byte[] data = java.nio.file.Files.readAllBytes(child.toPath());
                byte[] patched = replaceBytes(data, OLD_PREFIX_USR_BYTES, NEW_PREFIX_USR_BYTES);
                if (patched == null) patched = data;
                byte[] patchedHome = replaceBytes(patched, OLD_PREFIX_HOME_BYTES, NEW_PREFIX_HOME_BYTES);
                if (patchedHome != null) patched = patchedHome;
                if (patched != data) {
                    java.nio.file.Files.write(child.toPath(), patched);
                    patchedFileCount++;
                }
            }
            // Symlinks cannot exist in the freshly extracted staging tree.
        }
        return patchedFileCount;
    }

    private static int indexOfBytes(byte[] data, byte[] pattern, int fromIndex) {
        outer:
        for (int i = fromIndex; i + pattern.length <= data.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /**
     * Returns a copy of {@code data} with every occurrence of {@code search}
     * replaced by {@code replacement} (which must have the same length), or
     * {@code null} if {@code search} was not found.
     */
    private static byte[] replaceBytes(byte[] data, byte[] search, byte[] replacement) {
        if (search.length != replacement.length)
            throw new IllegalArgumentException("Replacement must have the same length as the search string");
        // Find all match positions in the ORIGINAL data first, so a replacement
        // can never create (or hide) another match.
        ArrayList<Integer> positions = new ArrayList<>();
        int index = indexOfBytes(data, search, 0);
        while (index >= 0) {
            positions.add(index);
            index = indexOfBytes(data, search, index + search.length);
        }
        if (positions.isEmpty()) return null;
        byte[] result = Arrays.copyOf(data, data.length);
        for (int pos : positions)
            System.arraycopy(replacement, 0, result, pos, replacement.length);
        return result;
    }

    /**
     * Moves the patched staging tree into place at the app data dir root.
     * Top-level dirs go to {@code <data>/bin}, {@code <data>/etc}, ...; lib/ goes to
     * files/bootstrap-lib with a {@code <data>/lib} symlink, unless {@code <data>/lib}
     * is already a real directory (some devices), in which case lib/ is merged
     * into it. Throws a {@link RuntimeException} with a clear message on failure;
     * a later retry cleans up the partial state.
     */
    private static void moveStagingBootstrapIntoPlace(File stagingDir) {
        File appDataDir = TermuxConstants.TERMUX_INTERNAL_PRIVATE_APP_DATA_DIR;
        File filesDir = TermuxConstants.TERMUX_FILES_DIR;

        // lib/ first: decide its destination before moving the rest.
        File stagingLibDir = new File(stagingDir, "lib");
        File appDataLib = new File(appDataDir, "lib");
        File relocatedLibDir = new File(filesDir, BOOTSTRAP_LIB_DIR_NAME);
        if (FileUtils.directoryFileExists(appDataLib.getAbsolutePath(), false)) {
            // <data>/lib is a real directory on this device: merge staging/lib
            // children into it (no name collides with the app's own .so files).
            File[] libChildren = stagingLibDir.listFiles();
            if (libChildren == null)
                throw new RuntimeException("Cannot list staging lib directory \"" + stagingLibDir.getAbsolutePath() + "\"");
            for (File child : libChildren) {
                if (!child.renameTo(new File(appDataLib, child.getName())))
                    throw new RuntimeException("Moving \"" + child.getAbsolutePath() + "\" to \"" + appDataLib.getAbsolutePath() + "\" failed");
            }
            if (!stagingLibDir.delete())
                throw new RuntimeException("Removing empty staging lib directory \"" + stagingLibDir.getAbsolutePath() + "\" failed");
            if (!new File(appDataLib, "libandroid-support.so").isFile())
                throw new RuntimeException("Merged <data>/lib directory does not contain the bootstrap libs (libandroid-support.so missing)");
        } else {
            // <data>/lib is the system symlink (already unlinked by cleanup) or
            // missing: point it at our own dir.
            if (!stagingLibDir.renameTo(relocatedLibDir))
                throw new RuntimeException("Moving staging lib directory \"" + stagingLibDir.getAbsolutePath() + "\" to \"" + relocatedLibDir.getAbsolutePath() + "\" failed");
            try {
                Os.symlink("files/" + BOOTSTRAP_LIB_DIR_NAME, appDataLib.getAbsolutePath());
            } catch (Exception e) {
                throw new RuntimeException("Creating <data>/lib symlink failed: " + e.getMessage(), e);
            }
            // Verify the symlink resolves to the bootstrap libs right away (a real
            // lib file, present before the SYMLINKS.txt links are created). If it
            // does not resolve here, bash will fail to load later.
            if (!new File(appDataLib, "libandroid-support.so").isFile())
                throw new RuntimeException("Created <data>/lib symlink does not resolve to the bootstrap libs (libandroid-support.so missing under \"" + appDataLib.getAbsolutePath() + "\")");
        }

        // Move the remaining top-level entries (dirs + SYMLINKS.txt).
        File[] entries = stagingDir.listFiles();
        if (entries == null)
            throw new RuntimeException("Cannot list staging directory \"" + stagingDir.getAbsolutePath() + "\"");
        for (File entry : entries) {
            File dest = new File(appDataDir, entry.getName());
            if (!entry.renameTo(dest))
                throw new RuntimeException("Moving \"" + entry.getAbsolutePath() + "\" to \"" + dest.getAbsolutePath() + "\" failed");
        }
        // Staging dir should be empty now; remove it (non-fatal if it fails).
        if (!stagingDir.delete())
            Logger.logInfo(LOG_TAG, "Failed to delete empty staging directory \"" + stagingDir.getAbsolutePath() + "\".");
    }

}
