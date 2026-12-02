package pl.iconchanger

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Buduje paczkę „Moje ikony” i uruchamia jej instalację (wspólne dla obu ekranów). */
object PackFlow {
    fun buildAndInstall(activity: AppCompatActivity, onFinished: () -> Unit = {}) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity)
                .setTitle("Potrzebne jedno pozwolenie")
                .setMessage(
                    "Telefon musi pozwolić tej aplikacji zainstalować paczkę „Moje ikony”.\n\n" +
                    "Włącz „Zezwalaj z tego źródła”, wróć tutaj i naciśnij jeszcze raz „Zmień ikonę”."
                )
                .setPositiveButton("Otwórz ustawienia") { _, _ ->
                    activity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                    )
                }
                .setNegativeButton("Anuluj", null)
                .show()
            onFinished()
            return
        }
        val progress = AlertDialog.Builder(activity)
            .setMessage("Tworzę paczkę „Moje ikony”…")
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val r = PackBuilder(activity).build()
                    Installer.install(activity, r.apk)
                    r
                }
            }
            progress.dismiss()
            onFinished()
            result.onSuccess { r ->
                val skipped = if (r.skipped.isEmpty()) "" else
                    "\n\nPominięto (odinstalowane): ${r.skipped.joinToString()}"
                AlertDialog.Builder(activity)
                    .setTitle("Prawie gotowe ✔")
                    .setMessage(
                        "1. W oknie systemu naciśnij „Zainstaluj” / „Aktualizuj”.\n\n" +
                        "2. Wyjdź na ekran główny, przytrzymaj ikonę aplikacji → „Edytuj” → " +
                        "wybierz paczkę „Moje ikony” → dotknij swoją ikonę → „Gotowe”.\n\n" +
                        "W paczce „Moje ikony” jest ${r.iconCount} Twoich ikon." + skipped
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }.onFailure { e ->
                AlertDialog.Builder(activity)
                    .setTitle("Błąd")
                    .setMessage(e.message ?: e.toString())
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }
}
