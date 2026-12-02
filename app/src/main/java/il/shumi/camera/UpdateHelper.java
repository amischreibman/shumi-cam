package il.shumi.camera;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.play.core.appupdate.AppUpdateInfo;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateManagerFactory;
import com.google.android.play.core.appupdate.AppUpdateOptions;
import com.google.android.play.core.install.InstallStateUpdatedListener;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

/**
 * In-app updates through Google Play (flexible flow).
 *
 * - Automatic check: once per app launch, when the home screen is shown. Can be turned off.
 *   An update the user declined is not offered again automatically, only on a manual check.
 * - Manual check: "check for updates" button on the home screen.
 * - The download runs in the background; the install (which restarts the app) is offered
 *   only on the home screen, so a running camera or viewer is never interrupted.
 *
 * Automatic installation of updates is a Google Play Store setting that an app cannot change,
 * so the page offers a shortcut to the app's Play Store page where it is set.
 */
final class UpdateHelper {

    /** Tells whether the app is busy (camera or viewer running) and must not restart */
    interface BusyCheck {
        boolean isBusy();
    }

    private static final String PREFS = "updates";
    private static final String KEY_AUTO_CHECK = "auto_check";
    private static final String KEY_DECLINED_VERSION = "declined_version";

    private final ComponentActivity activity;
    private final BusyCheck busy;
    private final AppUpdateManager manager;
    private final SharedPreferences prefs;
    private final ActivityResultLauncher<IntentSenderRequest> launcher;

    private boolean autoCheckDone = false;
    private boolean installPromptPending = false;
    private boolean installDialogShown = false;
    private int offeredVersion = -1;

    private final InstallStateUpdatedListener installListener = state -> {
        if (state.installStatus() == InstallStatus.DOWNLOADED) onDownloaded();
    };

    /** Must be created in onCreate (registers an activity result launcher) */
    UpdateHelper(ComponentActivity activity, BusyCheck busy) {
        this.activity = activity;
        this.busy = busy;
        this.manager = AppUpdateManagerFactory.create(activity);
        this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.launcher = activity.registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(),
                result -> {
                    // The user turned down the Play update dialog: do not offer this version automatically again
                    if (result.getResultCode() != Activity.RESULT_OK && offeredVersion > 0) {
                        prefs.edit().putInt(KEY_DECLINED_VERSION, offeredVersion).apply();
                    }
                });
        manager.registerListener(installListener);
    }

    boolean isAutoCheck() {
        return prefs.getBoolean(KEY_AUTO_CHECK, true);
    }

    void setAutoCheck(boolean on) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, on).apply();
    }

    /** Called whenever the page mode changes */
    void onModeChanged() {
        if (busy.isBusy()) return;
        if (installPromptPending) {
            showInstallPrompt();
        } else if (!autoCheckDone && isAutoCheck()) {
            autoCheckDone = true;
            check(false);
        }
    }

    /** Called from onResume: an update may have finished downloading while the app was in the background */
    void onResume() {
        manager.getAppUpdateInfo().addOnSuccessListener(info -> {
            if (info.installStatus() == InstallStatus.DOWNLOADED) onDownloaded();
        });
    }

    void onDestroy() {
        manager.unregisterListener(installListener);
    }

    /** Manual check from the page button */
    void checkNow() {
        check(true);
    }

    private void check(final boolean manual) {
        manager.getAppUpdateInfo()
                .addOnSuccessListener(info -> handleInfo(info, manual))
                .addOnFailureListener(e -> {
                    // Typical cause: the app was not installed from Google Play, or there is no connection
                    if (manual) toast("לא ניתן לבדוק עדכונים כרגע. הבדיקה פועלת רק כשהאפליקציה הותקנה מ-Google Play ויש חיבור לאינטרנט.");
                });
    }

    private void handleInfo(AppUpdateInfo info, boolean manual) {
        if (info.installStatus() == InstallStatus.DOWNLOADED) {
            onDownloaded();
            return;
        }
        if (info.installStatus() == InstallStatus.DOWNLOADING
                || info.installStatus() == InstallStatus.PENDING) {
            if (manual) toast("העדכון כבר בהורדה");
            return;
        }
        boolean available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                && info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE);
        if (!available) {
            if (manual) toast("מותקנת הגרסה האחרונה");
            return;
        }
        if (!manual && prefs.getInt(KEY_DECLINED_VERSION, -1) == info.availableVersionCode()) return;
        offeredVersion = info.availableVersionCode();
        manager.startUpdateFlowForResult(info, launcher,
                AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE));
    }

    private void onDownloaded() {
        if (busy.isBusy()) {
            // Wait for the home screen so the camera or viewer keeps running
            installPromptPending = true;
        } else {
            showInstallPrompt();
        }
    }

    private void showInstallPrompt() {
        installPromptPending = false;
        if (installDialogShown || activity.isFinishing()) return;
        installDialogShown = true;
        new AlertDialog.Builder(activity)
                .setTitle("עדכון מוכן להתקנה")
                .setMessage("גרסה חדשה הורדה. האפליקציה תיסגר ותיפתח מחדש לסיום ההתקנה.")
                .setPositiveButton("התקנה עכשיו", (d, w) -> manager.completeUpdate())
                .setNegativeButton("אחר כך", null)
                .setOnDismissListener(d -> installDialogShown = false)
                .show();
    }

    /** Opens the app's Play Store page, where automatic updates are turned on or off (⋮ menu) */
    void openStorePage() {
        String pkg = activity.getPackageName();
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg))
                    .setPackage("com.android.vending"));
        } catch (ActivityNotFoundException e) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)));
            } catch (ActivityNotFoundException ignored) {
                // No store and no browser
            }
        }
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }
}
