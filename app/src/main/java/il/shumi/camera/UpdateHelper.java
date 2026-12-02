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

import java.util.HashMap;
import java.util.Map;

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

    // Message keys, in the order used by the per-language tables below
    private static final int S_CHECK_FAILED = 0, S_DOWNLOADING = 1, S_UP_TO_DATE = 2,
            S_READY_TITLE = 3, S_READY_TEXT = 4, S_INSTALL_NOW = 5, S_LATER = 6;
    private static final Map<String, String[]> TEXTS = new HashMap<>();
    static {
        TEXTS.put("he", new String[]{
                "לא ניתן לבדוק עדכונים כרגע. הבדיקה פועלת רק כשהאפליקציה הותקנה מ-Google Play ויש חיבור לאינטרנט.",
                "העדכון כבר בהורדה",
                "מותקנת הגרסה האחרונה",
                "עדכון מוכן להתקנה",
                "גרסה חדשה הורדה. האפליקציה תיסגר ותיפתח מחדש לסיום ההתקנה.",
                "התקנה עכשיו",
                "אחר כך"});
        TEXTS.put("en", new String[]{
                "Can't check for updates right now. Checking works only when the app was installed from Google Play and there is an internet connection.",
                "The update is already downloading",
                "You have the latest version",
                "Update ready to install",
                "A new version has been downloaded. The app will close and reopen to finish installing.",
                "Install now",
                "Later"});
        TEXTS.put("ru", new String[]{
                "Сейчас невозможно проверить обновления. Проверка работает, только если приложение установлено из Google Play и есть подключение к интернету.",
                "Обновление уже загружается",
                "Установлена последняя версия",
                "Обновление готово к установке",
                "Новая версия загружена. Приложение закроется и откроется снова, чтобы завершить установку.",
                "Установить сейчас",
                "Позже"});
        TEXTS.put("de", new String[]{
                "Updates können gerade nicht geprüft werden. Die Prüfung funktioniert nur, wenn die App aus Google Play installiert wurde und eine Internetverbindung besteht.",
                "Das Update wird bereits heruntergeladen",
                "Die neueste Version ist installiert",
                "Update bereit zur Installation",
                "Eine neue Version wurde heruntergeladen. Die App wird geschlossen und neu geöffnet, um die Installation abzuschließen.",
                "Jetzt installieren",
                "Später"});
        TEXTS.put("fr", new String[]{
                "Impossible de rechercher les mises à jour pour le moment. La vérification ne fonctionne que si l'application a été installée depuis Google Play et qu'une connexion Internet est disponible.",
                "La mise à jour est déjà en cours de téléchargement",
                "Vous avez la dernière version",
                "Mise à jour prête à être installée",
                "Une nouvelle version a été téléchargée. L'application va se fermer et se rouvrir pour terminer l'installation.",
                "Installer maintenant",
                "Plus tard"});
    }

    /** Language chosen on the page; Hebrew until the page reports it */
    private volatile String lang = "he";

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

    /** Called by the page whenever the user picks a language */
    void setLanguage(String code) {
        if (code != null && TEXTS.containsKey(code)) lang = code;
    }

    private String text(int key) {
        return TEXTS.get(lang)[key];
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
                    if (manual) toast(text(S_CHECK_FAILED));
                });
    }

    private void handleInfo(AppUpdateInfo info, boolean manual) {
        if (info.installStatus() == InstallStatus.DOWNLOADED) {
            onDownloaded();
            return;
        }
        if (info.installStatus() == InstallStatus.DOWNLOADING
                || info.installStatus() == InstallStatus.PENDING) {
            if (manual) toast(text(S_DOWNLOADING));
            return;
        }
        boolean available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                && info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE);
        if (!available) {
            if (manual) toast(text(S_UP_TO_DATE));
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
                .setTitle(text(S_READY_TITLE))
                .setMessage(text(S_READY_TEXT))
                .setPositiveButton(text(S_INSTALL_NOW), (d, w) -> manager.completeUpdate())
                .setNegativeButton(text(S_LATER), null)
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
