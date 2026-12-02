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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {
    private lateinit var store: ChoiceStore
    private lateinit var adapter: AppAdapter
    private lateinit var info: TextView
    private lateinit var chipPacks: Chip
    private lateinit var chipShizuku: Chip
    private lateinit var chipBase: Chip
    private var packs: List<IconPack> = emptyList()
    private lateinit var buildButton: MaterialButton
    private lateinit var shapeButton: MaterialButton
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
        chipPacks = findViewById(R.id.chipPacks)
        chipShizuku = findViewById(R.id.chipShizuku)
        chipBase = findViewById(R.id.chipBase)
        chipBase.setOnClickListener {
            PackFlow.chooseBasePack(this, packs) {
                refresh()
                AlertDialog.Builder(this)
                    .setTitle("Paczka bazowa")
                    .setMessage(
                        "Wszystkie pozostałe aplikacje dostaną ikony z tej paczki, przycięte do " +
                        "Twojego kształtu. Twoje wybrane ikony mają pierwszeństwo.\n\n" +
                        "Najlepiej działa, gdy „Moje ikony” są ustawione jako styl ikon telefonu."
                    )
                    .setPositiveButton("Aktualizuj teraz") { _, _ -> buildPack() }
                    .setNegativeButton("Później", null)
                    .show()
            }
        }
        findViewById<View>(R.id.tip).setOnClickListener { showGlobalHelp() }
        buildButton = findViewById(R.id.build)
        shapeButton = findViewById(R.id.shape)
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
                        .setMessage("Usunąć tę ikonę z „Moich ikon”?")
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
        findViewById<TextInputEditText>(R.id.search).doAfterTextChanged {
            adapter.query = it?.toString().orEmpty(); adapter.apply()
        }
        findViewById<ChipGroup>(R.id.filter).setOnCheckedStateChangeListener { _, ids ->
            adapter.onlyChanged = ids.firstOrNull() == R.id.chipChanged; adapter.apply()
        }
        buildButton.setOnClickListener { buildPack() }
        shapeButton.setOnClickListener {
            PackFlow.chooseShape(this) {
                refresh()
                if (store.all().isNotEmpty()) buildPack()
            }
        }
        chipShizuku.setOnClickListener { showShizukuInfo() }

        try { Shizuku.addRequestPermissionResultListener(shizukuListener) } catch (e: Throwable) {}
        ShizukuInstall.requestIfNeeded()

        lifecycleScope.launch {
            val (apps, packs) = withContext(Dispatchers.IO) {
                Apps.load(this@MainActivity) to IconPackManager(this@MainActivity).installedPacks()
            }
            progress.isVisible = false
            packCount = packs.size
            this@MainActivity.packs = packs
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
            AlertDialog.Builder(this)
                .setTitle("Nie udało się ustawić automatycznie")
                .setMessage(
                    "Ikona jest w paczce „Moje ikony” – możesz ją ustawić ręcznie: " +
                    "przytrzymaj ikonę → Edytuj → „Moje ikony”.\n\n" +
                    "Szczegóły (zrób zrzut ekranu, jeśli chcesz to zgłosić):\n$log"
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun refresh() {
        val chosen = store.all().size
        info.text = if (packCount == 0)
            "Nie znaleziono paczek ikon – zainstaluj jakąś z Google Play."
        else "Wybierz aplikację, potem ikonę z dowolnej paczki."
        chipPacks.text = "Paczki ikon: $packCount"
        val base = PackFlow.basePack(this)
        chipBase.text = "Baza: " + (packs.firstOrNull { it.packageName == base }?.label ?: "brak")
        chipShizuku.text = when {
            ShizukuInstall.granted() -> "Shizuku: zmiana od razu ✔"
            ShizukuInstall.running() -> "Shizuku: daj dostęp"
            else -> "Shizuku: wyłączone"
        }
        shapeButton.text = "Kształt: ${ShapeSettings.get(this).label.substringBefore(" (")}"
        buildButton.text = "Aktualizuj ($chosen)"
        buildButton.isEnabled = chosen > 0 || base != null || PackFlow.includeAll(this)
        adapter.apply()
    }

    private fun showShizukuInfo() {
        if (ShizukuInstall.running() && !ShizukuInstall.granted()) {
            ShizukuInstall.requestIfNeeded(); return
        }
        val refresh = PackFlow.refreshLauncher(this)
        AlertDialog.Builder(this)
            .setTitle("Shizuku")
            .setMessage(
                if (ShizukuInstall.granted())
                    "Działa ✔ Zmiany ikon i kształtu zapisują się w tle, bez okna instalacji, " +
                    "a ekran główny od razu je pokazuje."
                else
                    "Uruchom aplikację Shizuku (przez debugowanie bezprzewodowe), a potem wróć tutaj. " +
                    "Wtedy ikony będą się zmieniać od razu, bez okna „Zainstaluj”."
            )
            .setMultiChoiceItems(
                arrayOf(
                    "Odśwież ekran główny po zmianie (zalecane)",
                    "Eksperyment: klikaj „Edytuj” za mnie (widoczne)"
                ),
                booleanArrayOf(refresh, PackFlow.autoApply(this))
            ) { _, which, checked ->
                if (which == 0) PackFlow.setRefreshLauncher(this, checked)
                else PackFlow.setAutoApply(this, checked)
            }
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showGlobalHelp() {
        AlertDialog.Builder(this)
            .setTitle("Jak to działa")
            .setMessage(
                "„Moje ikony” zawierają WSZYSTKIE Twoje aplikacje: wybrane przez Ciebie ikony, " +
                "a reszta – ikonę z paczki bazowej albo własną – wszystko w jednym kształcie.\n\n" +
                "1. Naciśnij „Aktualizuj”.\n" +
                "2. Ustaw raz w telefonie: Ustawienia → Tapety i styl → Ikony → „Moje ikony”.\n\n" +
                "Potem każda zmiana ikony i kształtu (przycisk „Kształt” tutaj) pojawia się sama. " +
                "Z Shizuku – w tle, bez żadnych okien."
            )
            .setMultiChoiceItems(
                arrayOf("Wszystkie aplikacje w „Moich ikonach” (zalecane)"),
                booleanArrayOf(PackFlow.includeAll(this))
            ) { _, _, checked -> PackFlow.setIncludeAll(this, checked); refresh() }
            .setPositiveButton("OK", null)
            .show()
    }

    private fun buildPack() {
        buildButton.isEnabled = false
        PackFlow.buildAndInstall(this) { refresh() }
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
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val label: TextView = v.findViewById(R.id.label)
            val pkg: TextView = v.findViewById(R.id.pkg)
            val chosenBox: View = v.findViewById(R.id.chosenBox)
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
            h.chosenBox.isVisible = has
            if (has) {
                val key = "chosen:${app.packageName}:${store.version(app.packageName)}:${ShapeSettings.get(this@MainActivity)}"
                IconLoader.load(h.chosen, lifecycleScope, key) { store.loadShaped(app.packageName) }
            }
            h.itemView.setOnClickListener { onClick(app) }
            h.itemView.setOnLongClickListener { onLongClick(app); true }
        }
    }
}
