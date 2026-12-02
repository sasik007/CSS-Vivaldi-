package pl.iconchanger

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IconPickerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_ACTIVITY = "activity"
        const val EXTRA_LABEL = "label"
        private const val ICON_SIZE = 256
        private const val THUMB = 160
    }

    /** Co pokazuje siatka. */
    private class Listing(
        val base: List<PackIcon>,      // bez wyszukiwania
        val pool: List<PackIcon>,      // przeszukiwane
        val multiPack: Boolean,        // pokazywać nazwę paczki pod ikoną
        val status: String,
        val empty: String,
    )

    private lateinit var appPkg: String
    private lateinit var appActivity: String
    private lateinit var appLabel: String
    private lateinit var manager: IconPackManager
    private lateinit var store: ChoiceStore
    private lateinit var prefs: IconPrefs

    private lateinit var preview: ImageView
    private lateinit var saveButton: MaterialButton
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var emptyView: TextView
    private lateinit var unlisted: MaterialSwitch
    private lateinit var selThumb: ImageView
    private lateinit var selName: TextView
    private lateinit var selPack: TextView
    private lateinit var gridManager: GridLayoutManager

    private var packs: List<IconPack> = emptyList()
    private var selected: Bitmap? = null
    private var selectedIcon: PackIcon? = null
    private var loadJob: Job? = null
    private var reload: () -> Unit = {}
    private val adapter = IconAdapter()

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeSquare(uri) }
            if (bmp != null) {
                adapter.selectedKey = null
                selectedIcon = null
                select(bmp, "Obraz z galerii", "Galeria")
            } else Toast.makeText(this@IconPickerActivity, "Nie udało się wczytać obrazu", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_picker)
        appPkg = intent.getStringExtra(EXTRA_PKG) ?: return finish()
        appActivity = intent.getStringExtra(EXTRA_ACTIVITY) ?: return finish()
        appLabel = intent.getStringExtra(EXTRA_LABEL) ?: appPkg
        manager = IconPackManager(this)
        store = ChoiceStore(this)
        prefs = IconPrefs(this)

        preview = findViewById(R.id.preview)
        saveButton = findViewById(R.id.save)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        emptyView = findViewById(R.id.empty)
        unlisted = findViewById(R.id.unlisted)
        selThumb = findViewById(R.id.selThumb)
        selName = findViewById(R.id.selName)
        selPack = findViewById(R.id.selPack)
        val grid = findViewById<RecyclerView>(R.id.grid)
        val columns = findViewById<MaterialButton>(R.id.columns)

        findViewById<TextView>(R.id.appName).text = appLabel
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        try {
            findViewById<ImageView>(R.id.original)
                .setImageDrawable(packageManager.getActivityIcon(ComponentName(appPkg, appActivity)))
        } catch (e: Exception) { /* brak */ }
        if (store.has(appPkg)) preview.setImageBitmap(store.loadShaped(appPkg))

        gridManager = GridLayoutManager(this, prefs.columns)
        grid.layoutManager = gridManager
        grid.adapter = adapter
        columns.text = "${prefs.columns}"
        columns.setOnClickListener {
            prefs.columns = when (prefs.columns) { 4 -> 5; 5 -> 6; else -> 4 }
            columns.text = "${prefs.columns}"
            gridManager.spanCount = prefs.columns
        }

        findViewById<TextInputEditText>(R.id.search).doAfterTextChanged {
            adapter.filter(it?.toString().orEmpty()); updateEmpty()
        }
        saveButton.setOnClickListener { selected?.let { applyIcon(it) } }
        unlisted.setOnCheckedChangeListener { _, _ -> reload() }

        setupShapeChips()

        lifecycleScope.launch {
            packs = withContext(Dispatchers.IO) { manager.installedPacks() }
            setupSourceChips()
        }
    }

    // ---------- Chipy ----------

    private fun newChip(group: ChipGroup, text: String, checkable: Boolean = true): Chip {
        val chip = LayoutInflater.from(this).inflate(R.layout.chip_filter, group, false) as Chip
        chip.id = View.generateViewId()
        chip.text = text
        chip.isCheckable = checkable
        group.addView(chip)
        return chip
    }

    private fun setupShapeChips() {
        val group = findViewById<ChipGroup>(R.id.shapes)
        val current = ShapeSettings.get(this)
        for (shape in IconShape.values()) {
            val chip = newChip(group, shape.label.substringBefore(" ("))
            chip.isChecked = shape == current
            chip.setOnClickListener {
                ShapeSettings.set(this, shape)
                val src = selected ?: store.load(appPkg)
                src?.let { preview.setImageBitmap(IconShaper.apply(it, shape)) }
                selected?.let { selThumb.setImageBitmap(IconShaper.apply(it, shape)) }
                adapter.notifyDataSetChanged() // miniatury w nowym kształcie
            }
        }
    }

    private fun setupSourceChips() {
        val group = findViewById<ChipGroup>(R.id.sources)
        val first = newChip(group, "★ Pasujące").apply { setOnClickListener { loadMatches() } }
        newChip(group, "♥ Ulubione").setOnClickListener { loadList(prefs.favorites(), "Ulubione") }
        newChip(group, "🕘 Ostatnie").setOnClickListener { loadList(prefs.recent(), "Ostatnie") }
        for (pack in packs) {
            val chip = newChip(group, pack.label)
            runCatching { chip.chipIcon = packageManager.getApplicationIcon(pack.packageName) }
            chip.isChipIconVisible = true
            chip.setOnClickListener { loadPack(pack) }
        }
        newChip(group, "🖼 Galeria", checkable = false).setOnClickListener { pickImage.launch("image/*") }
        first.isChecked = true
        if (packs.isEmpty()) {
            status.text = "Brak paczek ikon – możesz wybrać obraz z galerii."
            unlisted.isVisible = false
        }
        loadMatches()
    }

    // ---------- Wczytywanie ----------

    private fun runLoad(message: String, block: () -> Listing) {
        loadJob?.cancel()
        progress.isVisible = true
        emptyView.isVisible = false
        status.text = message
        adapter.setItems(emptyList(), emptyList(), false)
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(block) }
            progress.isVisible = false
            result.onSuccess {
                adapter.setItems(it.base, it.pool, it.multiPack)
                status.text = it.status
                emptyView.text = it.empty
            }.onFailure {
                status.text = "Błąd: ${it.message}"
            }
            updateEmpty()
        }
    }

    private fun updateEmpty() {
        emptyView.isVisible = !progress.isVisible && adapter.itemCount == 0
        if (emptyView.isVisible && adapter.hasQuery) emptyView.text = "Brak ikon pasujących do wyszukiwania"
    }

    /** Ikona tej aplikacji z każdej paczki + wyszukiwanie we wszystkich paczkach. */
    private fun loadMatches() {
        reload = ::loadMatches
        val withUnlisted = unlisted.isChecked
        runLoad("Szukam ikon „$appLabel” we wszystkich paczkach…") {
            val activities = Apps.launcherActivities(this, appPkg)
            val matches = ArrayList<PackIcon>()
            val pool = ArrayList<PackIcon>()
            for (pack in packs) {
                val data = runCatching { manager.loadPackCached(pack.packageName, withUnlisted) }
                    .getOrNull() ?: continue
                manager.findMatch(data, appPkg, activities)?.let { m ->
                    data.icons.firstOrNull { it.name == m }?.let { matches += it }
                }
                pool += data.icons
            }
            Listing(
                matches, pool, true,
                "${matches.size} pasujących • szukaj we wszystkich ${pool.size} ikonach",
                "Żadna paczka nie ma gotowej ikony dla tej aplikacji.\nWpisz nazwę w wyszukiwarkę – szuka we wszystkich paczkach."
            )
        }
    }

    private fun loadList(entries: List<String>, title: String) {
        reload = { loadList(if (title == "Ulubione") prefs.favorites() else prefs.recent(), title) }
        runLoad("Wczytywanie…") {
            val icons = entries.mapNotNull { manager.resolve(it) }
            Listing(
                icons, icons, true, "$title: ${icons.size}",
                if (title == "Ulubione") "Brak ulubionych.\nPrzytrzymaj ikonę, aby dodać ją do ulubionych."
                else "Tu pojawią się ikony, których ostatnio użyłeś."
            )
        }
    }

    private fun loadPack(pack: IconPack) {
        reload = { loadPack(pack) }
        val withUnlisted = unlisted.isChecked
        runLoad("Wczytywanie ${pack.label}…") {
            val data = manager.loadPackCached(pack.packageName, withUnlisted)
            val match = manager.findMatch(data, appPkg, Apps.launcherActivities(this, appPkg))
            val icons = if (match == null) data.icons else {
                val (m, rest) = data.icons.partition { it.name == match }
                m + rest
            }
            val hidden = data.icons.count { !it.listed }
            Listing(
                icons, icons, false,
                "${pack.label}: ${icons.size} ikon" + if (hidden > 0) " ($hidden ukrytych w OxygenOS)" else "",
                "Ta paczka nie ma ikon."
            )
        }
    }

    // ---------- Wybór ----------

    private fun packLabel(pkg: String) = packs.firstOrNull { it.packageName == pkg }?.label ?: pkg
    private fun pretty(name: String) = name.replace('_', ' ')

    private fun select(bmp: Bitmap, name: String, pack: String) {
        selected = bmp
        val shaped = IconShaper.apply(bmp, ShapeSettings.get(this))
        preview.setImageBitmap(shaped)
        selThumb.setImageBitmap(shaped)
        selName.text = name
        selPack.text = pack
        saveButton.isEnabled = true
    }

    private fun selectIcon(item: PackIcon) {
        adapter.selectedKey = IconPrefs.key(item)
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { manager.loadBitmap(item.pack, item.resId, ICON_SIZE) }
            if (bmp != null) {
                selectedIcon = item
                select(bmp, pretty(item.name), packLabel(item.pack))
            } else Toast.makeText(this@IconPickerActivity, "Nie da się wczytać tej grafiki", Toast.LENGTH_SHORT).show()
        }
    }

    /** Przytrzymanie: duży podgląd, ulubione. */
    private fun showDetails(item: PackIcon) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { manager.loadBitmap(item.pack, item.resId, ICON_SIZE) } ?: return@launch
            val size = (120 * resources.displayMetrics.density).toInt()
            val row = LinearLayout(this@IconPickerActivity).apply {
                gravity = Gravity.CENTER
                setPadding(0, size / 6, 0, 0)
                for (b in listOf(bmp, IconShaper.apply(bmp, ShapeSettings.get(this@IconPickerActivity)))) {
                    addView(ImageView(context).apply {
                        setImageBitmap(b)
                        layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins(size / 8, 0, size / 8, 0) }
                    })
                }
            }
            val k = IconPrefs.key(item)
            MaterialAlertDialogBuilder(this@IconPickerActivity)
                .setTitle(pretty(item.name))
                .setMessage("${packLabel(item.pack)}\nOryginał  •  w Twoim kształcie")
                .setView(row)
                .setPositiveButton("Wybierz") { _, _ -> selectIcon(item) }
                .setNeutralButton(if (prefs.isFav(k)) "♥ Usuń z ulubionych" else "♡ Do ulubionych") { _, _ ->
                    val fav = prefs.toggleFav(k)
                    Toast.makeText(this@IconPickerActivity,
                        if (fav) "Dodano do ulubionych" else "Usunięto z ulubionych", Toast.LENGTH_SHORT).show()
                    adapter.notifyDataSetChanged()
                }
                .setNegativeButton("Zamknij", null)
                .show()
        }
    }

    private fun applyIcon(bmp: Bitmap) {
        store.save(appPkg, bmp)
        selectedIcon?.let { prefs.addRecent(IconPrefs.key(it)) }
        saveButton.isEnabled = false
        PackFlow.buildAndInstall(this, AppEntry(appLabel, appPkg, appActivity)) {
            saveButton.isEnabled = true
        }
    }

    private fun decodeSquare(uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0) return null
        var sample = 1
        while (minOf(opts.outWidth, opts.outHeight) / (sample * 2) >= ICON_SIZE) sample *= 2
        val src = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val side = minOf(src.width, src.height)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        val out = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            src, Rect(left, top, left + side, top + side), Rect(0, 0, ICON_SIZE, ICON_SIZE), null
        )
        return out
    }

    // ---------- Siatka ----------

    private inner class IconAdapter : RecyclerView.Adapter<IconAdapter.VH>() {
        private var base: List<PackIcon> = emptyList()
        private var pool: List<PackIcon> = emptyList()
        private var shown: List<PackIcon> = emptyList()
        private var multiPack = false
        private var query = ""
        val hasQuery get() = query.isNotEmpty()
        var selectedKey: String? = null
            set(value) { field = value; notifyDataSetChanged() }

        fun setItems(base: List<PackIcon>, pool: List<PackIcon>, multiPack: Boolean) {
            this.base = base; this.pool = pool; this.multiPack = multiPack; filter(query)
        }

        fun filter(q: String) {
            query = q.trim().lowercase().replace(' ', '_')
            shown = if (query.isEmpty()) base
                    else pool.filter { it.name.lowercase().contains(query) }.take(4000)
            notifyDataSetChanged()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.icon)
            val name: TextView = v.findViewById(R.id.name)
            val fav: TextView = v.findViewById(R.id.fav)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_icon, parent, false))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val item = shown[position]
            val key = IconPrefs.key(item)
            val shape = ShapeSettings.get(this@IconPickerActivity)
            h.name.isVisible = multiPack
            if (multiPack) h.name.text = packLabel(item.pack)
            h.fav.isVisible = prefs.isFav(key)
            if (key == selectedKey) h.itemView.setBackgroundResource(R.drawable.bg_selected)
            else h.itemView.background = null
            // miniatury od razu w wybranym kształcie
            IconLoader.load(h.icon, lifecycleScope, "thumb:$key:${item.resId}:$shape") {
                manager.loadBitmap(item.pack, item.resId, THUMB)?.let {
                    if (shape == IconShape.NONE) it else IconShaper.apply(it, shape, THUMB)
                }
            }
            h.itemView.setOnClickListener { selectIcon(item) }
            h.itemView.setOnLongClickListener { showDetails(item); true }
        }
    }
}
