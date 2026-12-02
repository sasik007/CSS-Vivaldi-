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
    private lateinit var shapeButton: Button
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
        shapeButton = findViewById(R.id.shape)
        shapeButton.setOnClickListener {
            PackFlow.chooseShape(this) {
                refresh()
                if (store.all().isNotEmpty()) buildPack()
            }
        }
        ShizukuInstall.requestIfNeeded()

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
            append("\nDotknij aplikację → dotknij ikonę → „Zmień ikonę”. Przytrzymaj, aby usunąć.")
            append(if (ShizukuInstall.granted()) "\nShizuku: aktywne – instalacja bez potwierdzania ✔" else "")
        }
        shapeButton.text = "Kształt ikon: ${ShapeSettings.get(this).label}"
        buildButton.text = "Zaktualizuj „Moje ikony” ($chosen)"
        buildButton.isEnabled = chosen > 0
        adapter.notifyDataSetChanged()
    }

    private fun buildPack() {
        buildButton.isEnabled = false
        buildButton.text = "Budowanie paczki…"
        PackFlow.buildAndInstall(this) { refresh() }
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
                val key = "chosen:${app.packageName}:${store.version(app.packageName)}:${ShapeSettings.get(this@MainActivity)}"
                IconLoader.load(h.chosen, lifecycleScope, key) { store.loadShaped(app.packageName) }
            }
            h.itemView.setOnClickListener { onClick(app) }
            h.itemView.setOnLongClickListener { onLongClick(app); true }
        }
    }

    @Suppress("unused")
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
