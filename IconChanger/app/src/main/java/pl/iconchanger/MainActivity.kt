package pl.iconchanger

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var store: ChoiceStore
    private lateinit var adapter: AppAdapter
    private lateinit var info: TextView
    private lateinit var buildButton: Button
    private var packCount = 0
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ChoiceStore(this)
        info = findViewById(R.id.info)
        buildButton = findViewById(R.id.build)
        val progress = findViewById<ProgressBar>(R.id.progress)
        val list = findViewById<RecyclerView>(R.id.list)

        adapter = AppAdapter(
            onClick = { app ->
                startActivity(
                    Intent(this, IconPickerActivity::class.java)
                        .putExtra(IconPickerActivity.EXTRA_PKG, app.packageName)
                        .putExtra(IconPickerActivity.EXTRA_ACTIVITY, app.activity)
                        .putExtra(IconPickerActivity.EXTRA_LABEL, app.label)
                )
            },
            onLongClick = { app ->
                if (store.has(app.packageName)) {
                    AlertDialog.Builder(this)
                        .setTitle(app.label)
                        .setMessage("Usunąć wybraną ikonę z „Moich ikon”?")
                        .setPositiveButton("Usuń") { _, _ ->
                            store.remove(app.packageName); refresh()
                        }
                        .setNegativeButton("Anuluj", null)
                        .show()
                }
            }
        )
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        findViewById<EditText>(R.id.search).doAfterTextChanged { adapter.filter(it?.toString().orEmpty()) }
        buildButton.setOnClickListener { buildPack() }

        lifecycleScope.launch {
            val (apps, packs) = withContext(Dispatchers.IO) {
                Apps.load(this@MainActivity) to IconPackManager(this@MainActivity).installedPacks()
            }
            progress.isVisible = false
            packCount = packs.size
            adapter.setItems(apps)
            loaded = true
            refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        if (loaded) refresh()
    }

    private fun refresh() {
        val chosen = store.all().size
        info.text = buildString {
            append(if (packCount == 0) "Nie znaleziono paczek ikon – zainstaluj jakąś z Google Play."
                   else "Znalezione paczki ikon: $packCount.")
            append("\nDotknij aplikację, aby wybrać jej ikonę. Przytrzymaj, aby usunąć wybór.")
        }
        buildButton.text = "Zbuduj i zainstaluj „Moje ikony” ($chosen)"
        buildButton.isEnabled = chosen > 0
        adapter.notifyDataSetChanged()
    }

    private fun buildPack() {
        if (!packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("Potrzebne pozwolenie")
                .setMessage("Aby zainstalować paczkę „Moje ikony”, zezwól tej aplikacji na instalowanie nieznanych aplikacji, a potem wróć i naciśnij przycisk ponownie.")
                .setPositiveButton("Otwórz ustawienia") { _, _ ->
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                    )
                }
                .setNegativeButton("Anuluj", null)
                .show()
            return
        }
        buildButton.isEnabled = false
        buildButton.text = "Budowanie paczki…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val r = PackBuilder(this@MainActivity).build()
                    Installer.install(this@MainActivity, r.apk)
                    r
                }
            }
            refresh()
            result.onSuccess { r ->
                val skippedText = if (r.skipped.isEmpty()) "" else
                    "\n\nPominięto (nie są zainstalowane): ${r.skipped.joinToString()}"
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Paczka gotowa (${r.iconCount} ikon)")
                    .setMessage(
                        "Potwierdź instalację/aktualizację w oknie systemu.\n\n" +
                        "Potem w OxygenOS:\n" +
                        "• przytrzymaj ikonę aplikacji → Edytuj → wybierz paczkę „Moje ikony” – " +
                        "zobaczysz tam tylko swoje wybrane ikony,\n" +
                        "• albo: Ustawienia → Tapety i styl → Ikony → „Moje ikony”, " +
                        "żeby podmienić od razu wszystkie wybrane.\n\n" +
                        "Po zmianach wystarczy znów nacisnąć „Zbuduj i zainstaluj” – paczka się zaktualizuje." +
                        skippedText
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }.onFailure { e ->
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Błąd")
                    .setMessage(e.message ?: e.toString())
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private inner class AppAdapter(
        val onClick: (AppEntry) -> Unit,
        val onLongClick: (AppEntry) -> Unit,
    ) : RecyclerView.Adapter<AppAdapter.VH>() {
        private var all: List<AppEntry> = emptyList()
        private var shown: List<AppEntry> = emptyList()
        private var query = ""

        fun setItems(items: List<AppEntry>) { all = items; filter(query) }

        fun filter(q: String) {
            query = q.trim().lowercase()
            shown = if (query.isEmpty()) all else all.filter {
                it.label.lowercase().contains(query) || it.packageName.contains(query)
            }
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val label: TextView = v.findViewById(R.id.label)
            val pkg: TextView = v.findViewById(R.id.pkg)
            val arrow: TextView = v.findViewById(R.id.arrow)
            val chosen: ImageView = v.findViewById(R.id.chosen)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val app = shown[position]
            h.label.text = app.label
            h.pkg.text = app.packageName
            IconLoader.load(h.icon, lifecycleScope, "app:${app.packageName}/${app.activity}") {
                packageManager.getActivityIcon(ComponentName(app.packageName, app.activity))
                    .toBitmap(144, 144)
            }
            val has = store.has(app.packageName)
            h.arrow.isVisible = has
            h.chosen.isVisible = has
            if (has) {
                val key = "chosen:${app.packageName}:${store.version(app.packageName)}"
                IconLoader.load(h.chosen, lifecycleScope, key) { store.load(app.packageName) }
            }
            h.itemView.setOnClickListener { onClick(app) }
            h.itemView.setOnLongClickListener { onLongClick(app); true }
        }
    }

    @Suppress("unused")
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
