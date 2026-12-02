package pl.iconchanger

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {
    private lateinit var store: ChoiceStore
    private lateinit var adapter: AppAdapter
    private lateinit var info: TextView
    private lateinit var empty: TextView
    private lateinit var shapeFab: ExtendedFloatingActionButton
    private var packCount = 0
    private var loaded = false

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { if (loaded) refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ChoiceStore(this)
        info = findViewById(R.id.info)
        empty = findViewById(R.id.empty)
        shapeFab = findViewById(R.id.shape)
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
                    MaterialAlertDialogBuilder(this)
                        .setTitle(app.label)
                        .setMessage("Usunąć tę ikonę z „Moich ikon”?")
                        .setPositiveButton("Usuń") { _, _ ->
                            store.remove(app.packageName); refresh()
                        }
                        .setNegativeButton("Anuluj", null)
                        .show()
                }
            }
        )
        val span = (resources.configuration.screenWidthDp / 88).coerceAtLeast(4)
        list.layoutManager = GridLayoutManager(this, span)
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy > 6) shapeFab.shrink() else if (dy < -6) shapeFab.extend()
            }
        })

        findViewById<TextInputEditText>(R.id.search).doAfterTextChanged {
            adapter.query = it?.toString().orEmpty(); adapter.apply()
        }
        findViewById<ChipGroup>(R.id.filter).setOnCheckedStateChangeListener { _, ids ->
            adapter.onlyChanged = ids.firstOrNull() == R.id.chipChanged; adapter.apply()
        }
        shapeFab.setOnClickListener {
            PackFlow.chooseShape(this) {
                refresh()
                if (store.all().isNotEmpty()) PackFlow.buildAndInstall(this) { refresh() }
            }
        }
        findViewById<View>(R.id.help).setOnClickListener { showHelp() }

        try { Shizuku.addRequestPermissionResultListener(shizukuListener) } catch (e: Throwable) {}
        ShizukuInstall.requestIfNeeded()

        lifecycleScope.launch {
            val (apps, packs) = withContext(Dispatchers.IO) {
                Apps.load(this@MainActivity) to IconPackManager(this@MainActivity).installedPacks()
            }
            progress.isVisible = false
            packCount = packs.size
            adapter.all = apps
            loaded = true
            refresh()
        }
    }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(shizukuListener) } catch (e: Throwable) {}
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (loaded) refresh()
        PackFlow.takeLastLog(this)?.let { log ->
            MaterialAlertDialogBuilder(this)
                .setTitle("Nie udało się")
                .setMessage(log)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun refresh() {
        val chosen = store.all().size
        info.text = buildString {
            append(if (packCount == 0) "Brak paczek ikon" else "$packCount paczek ikon")
            append(" • $chosen zmienionych")
            if (ShizukuInstall.granted()) append(" • Shizuku ✔")
        }
        shapeFab.text = ShapeSettings.get(this).label.substringBefore(" (")
        adapter.apply()
    }

    private fun showHelp() {
        val shizuku = when {
            ShizukuInstall.granted() -> "Shizuku: działa ✔ – „Moje ikony” aktualizują się w tle."
            ShizukuInstall.running() -> "Shizuku: uruchomione, ale bez dostępu – dotknij „Shizuku”."
            else -> "Shizuku: wyłączone – aktualizacja wymaga potwierdzenia instalacji."
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Jak zmienić ikonę")
            .setMessage(
                "1. Dotknij aplikację i wybierz ikonę.\n" +
                "2. Naciśnij „Zmień ikonę”.\n" +
                "3. Na ekranie głównym: przytrzymaj ikonę aplikacji → Edytuj → " +
                "„Moje ikony” → Twoja ikona jest pierwsza.\n\n" +
                "Przytrzymaj aplikację na liście, aby usunąć jej ikonę.\n\n$shizuku"
            )
            .setPositiveButton("OK", null)
            .setNeutralButton("Shizuku") { _, _ -> ShizukuInstall.requestIfNeeded(); refresh() }
            .setNegativeButton("Aktualizuj paczkę") { _, _ ->
                if (store.all().isNotEmpty()) PackFlow.buildAndInstall(this) { refresh() }
            }
            .show()
    }

    private inner class AppAdapter(
        val onClick: (AppEntry) -> Unit,
        val onLongClick: (AppEntry) -> Unit,
    ) : RecyclerView.Adapter<AppAdapter.VH>() {
        var all: List<AppEntry> = emptyList()
        var query = ""
        var onlyChanged = false
        private var shown: List<AppEntry> = emptyList()

        fun apply() {
            val q = query.trim().lowercase()
            shown = all.filter {
                (!onlyChanged || store.has(it.packageName)) &&
                    (q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.contains(q))
            }
            // zmienione na początku
            shown = shown.sortedByDescending { store.has(it.packageName) }
            notifyDataSetChanged()
            empty.isVisible = loaded && shown.isEmpty()
            empty.text = if (onlyChanged) "Nie zmieniłeś jeszcze żadnej ikony" else "Brak wyników"
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val badge: ImageView = v.findViewById(R.id.badge)
            val label: TextView = v.findViewById(R.id.label)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_app_grid, parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val app = shown[position]
            h.label.text = app.label
            val originalKey = "app:${app.packageName}/${app.activity}"
            val original: () -> android.graphics.Bitmap? = {
                packageManager.getActivityIcon(ComponentName(app.packageName, app.activity)).toBitmap(144, 144)
            }
            if (store.has(app.packageName)) {
                // duża = nowa ikona, mała w rogu = oryginał
                val key = "chosen:${app.packageName}:${store.version(app.packageName)}:${ShapeSettings.get(this@MainActivity)}"
                IconLoader.load(h.icon, lifecycleScope, key) { store.loadShaped(app.packageName) }
                h.badge.isVisible = true
                IconLoader.load(h.badge, lifecycleScope, originalKey, original)
            } else {
                h.badge.isVisible = false
                IconLoader.load(h.icon, lifecycleScope, originalKey, original)
            }
            h.itemView.setOnClickListener { onClick(app) }
            h.itemView.setOnLongClickListener { onLongClick(app); true }
        }
    }
}
