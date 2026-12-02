package pl.iconchanger

import android.content.Context
import com.android.apksig.ApkSigner
import java.io.BufferedOutputStream
import java.io.File
import java.security.KeyFactory
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object MyPack {
    const val PACKAGE = "pl.iconchanger.mypack"
    const val MAX_SLOTS = 300
    fun slotName(i: Int) = "slot_%03d".format(i)
}

/**
 * Buduje na telefonie paczkę ikon "Moje ikony": bierze gotowy szablon APK,
 * wstawia wybrane ikony w miejsca slot_XXX.png, generuje appfilter.xml
 * (która ikona należy do której aplikacji) i podpisuje APK.
 */
class PackBuilder(private val context: Context) {

    class Result(val apk: File, val iconCount: Int, val skipped: List<String>)

    fun build(): Result {
        val store = ChoiceStore(context)
        val chosen = store.all()
        val base = PackFlow.basePack(context)
        require(chosen.isNotEmpty() || base != null) { "Nie wybrano jeszcze żadnej ikony." }

        val appfilter = ArrayList<Axml.Node>()
        val drawables = arrayListOf(Axml.Node("category", listOf("title" to "Moje ikony")))
        val slotPng = HashMap<Int, ByteArray>()
        val skipped = ArrayList<String>()
        val shape = ShapeSettings.get(context)
        var count = 0

        fun add(pkg: String, activities: List<String>, bitmap: android.graphics.Bitmap) {
            // najnowsza ikona = slot_000, więc jest pierwsza w „Moje ikony”
            // niezależnie od tego, jak OxygenOS sortuje (OxygenOS i tak zapisuje kopię obrazka)
            val slot = count
            if (slot >= MyPack.MAX_SLOTS) { skipped += pkg; return }
            val bytes = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes)
            slotPng[slot] = bytes.toByteArray()
            val name = MyPack.slotName(slot)
            for (act in activities) {
                appfilter += Axml.Node(
                    "item",
                    listOf("component" to "ComponentInfo{$pkg/$act}", "drawable" to name)
                )
            }
            drawables += Axml.Node("item", listOf("drawable" to name))
            count++
        }

        // 1) Twoje wybrane ikony (najnowsze najpierw)
        for (pkg in chosen) {
            val activities = Apps.launcherActivities(context, pkg)
            val bmp = store.loadShaped(pkg)
            if (activities.isEmpty() || bmp == null) { skipped += pkg; continue }
            add(pkg, activities, bmp)
        }

        // 2) Paczka bazowa dla wszystkich pozostałych aplikacji
        if (base != null) runCatching {
            val manager = IconPackManager(context)
            val data = manager.loadPack(base, false)
            val ids = data.icons.associate { it.name to it.resId }
            for (app in Apps.load(context)) {
                if (app.packageName in chosen) continue
                val activities = Apps.launcherActivities(context, app.packageName)
                val match = manager.findMatch(data, app.packageName, activities) ?: continue
                val id = ids[match] ?: continue
                val bmp = manager.loadBitmap(base, id, IconShaper.SIZE) ?: continue
                add(app.packageName, activities, IconShaper.apply(bmp, shape))
            }
        }
        require(count > 0) { "Brak ikon do zapisania." }

        val template = File(context.cacheDir, "pack_template.apk")
        context.assets.open("pack_template.apk").use { inp ->
            template.outputStream().use { inp.copyTo(it) }
        }
        val unsigned = File(context.cacheDir, "pack_unsigned.apk")
        val signed = File(context.cacheDir, "MojeIkony.apk")

        rewrite(
            template, unsigned, slotPng,
            Axml.document("resources", appfilter),
            Axml.document("resources", drawables),
            mapOf(
                "assets/appfilter.xml" to Axml.text("resources", appfilter),
                "assets/drawable.xml" to Axml.text("resources", drawables),
            )
        )
        sign(unsigned, signed)
        unsigned.delete()
        template.delete()
        return Result(signed, count, skipped)
    }

    private fun rewrite(
        template: File,
        out: File,
        slotPng: Map<Int, ByteArray>,
        appfilter: ByteArray,
        drawableXml: ByteArray,
        extra: Map<String, ByteArray>,
    ) {
        val slotRegex = Regex("res/[^/]+/slot_(\\d+)\\.png")
        var replacedFilter = false
        ZipFile(template).use { zf ->
            ZipOutputStream(BufferedOutputStream(out.outputStream())).use { zos ->
                val names = HashSet<String>()
                for (e in zf.entries()) {
                    val name = e.name
                    if (name.startsWith("META-INF/") || e.isDirectory) continue
                    val data = when {
                        name.startsWith("res/") && name.endsWith("/appfilter.xml") -> {
                            replacedFilter = true; appfilter
                        }
                        name.startsWith("res/") && name.endsWith("/drawable.xml") -> drawableXml
                        else -> slotRegex.matchEntire(name)
                            ?.let { slotPng[it.groupValues[1].toInt()] }
                            ?: zf.getInputStream(e).use { it.readBytes() }
                    }
                    val stored = name == "resources.arsc" || name.endsWith(".png") ||
                        e.method == ZipEntry.STORED
                    put(zos, name, data, stored)
                    names += name
                }
                for ((name, data) in extra) if (name !in names) put(zos, name, data, false)
            }
        }
        check(replacedFilter) { "Uszkodzony szablon paczki (brak appfilter.xml)." }
    }

    private fun put(zos: ZipOutputStream, name: String, data: ByteArray, stored: Boolean) {
        val entry = ZipEntry(name)
        entry.time = 1_700_000_000_000L
        if (stored) {
            entry.method = ZipEntry.STORED
            entry.size = data.size.toLong()
            entry.compressedSize = data.size.toLong()
            entry.crc = CRC32().apply { update(data) }.value
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun sign(input: File, output: File) {
        val key = KeyFactory.getInstance("RSA").generatePrivate(
            PKCS8EncodedKeySpec(context.assets.open("pack_key.pk8").use { it.readBytes() })
        )
        val cert = context.assets.open("pack_cert.der").use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        @Suppress("DEPRECATION")
        val signer = ApkSigner.SignerConfig.Builder("MYPACK", key, listOf(cert)).build()
        output.delete()
        ApkSigner.Builder(listOf(signer))
            .setInputApk(input)
            .setOutputApk(output)
            .setMinSdkVersion(26)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(false)
            .build()
            .sign()
    }
}
