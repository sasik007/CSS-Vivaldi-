package pl.iconchanger

import java.io.ByteArrayOutputStream

/**
 * Minimalny zapis binarnego XML Androida (format, w którym są skompilowane
 * res/xml/appfilter.xml i drawable.xml wewnątrz APK).
 */
object Axml {
    class Node(val name: String, val attrs: List<Pair<String, String>>)

    private class Le {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF) }
        fun u32(v: Int) { u16(v and 0xFFFF); u16((v ushr 16) and 0xFFFF) }
        fun bytes(b: ByteArray) = out.write(b)
        fun size() = out.size()
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    fun document(root: String, children: List<Node>): ByteArray {
        val strings = LinkedHashMap<String, Int>()
        fun idx(s: String) = strings.getOrPut(s) { strings.size }
        idx(root)
        for (c in children) {
            idx(c.name)
            for ((k, v) in c.attrs) { idx(k); idx(v) }
        }

        val body = Le()
        fun start(name: String, attrs: List<Pair<String, String>>) {
            body.u16(0x0102); body.u16(16); body.u32(16 + 20 + 20 * attrs.size)
            body.u32(1); body.u32(-1)               // lineNumber, comment
            body.u32(-1); body.u32(idx(name))       // ns, name
            body.u16(20); body.u16(20); body.u16(attrs.size)
            body.u16(0); body.u16(0); body.u16(0)   // id/class/style index
            for ((k, v) in attrs) {
                body.u32(-1); body.u32(idx(k)); body.u32(idx(v))
                body.u16(8); body.out.write(0); body.out.write(0x03) // TYPE_STRING
                body.u32(idx(v))
            }
        }
        fun end(name: String) {
            body.u16(0x0103); body.u16(16); body.u32(24)
            body.u32(1); body.u32(-1)
            body.u32(-1); body.u32(idx(name))
        }

        start(root, emptyList())
        for (c in children) { start(c.name, c.attrs); end(c.name) }
        end(root)

        val pool = stringPool(strings.keys.toList())
        val doc = Le()
        doc.u16(0x0003); doc.u16(8); doc.u32(8 + pool.size + body.size())
        doc.bytes(pool)
        doc.bytes(body.toByteArray())
        return doc.toByteArray()
    }

    private fun stringPool(strings: List<String>): ByteArray {
        val data = Le()
        val offsets = ArrayList<Int>()
        for (s in strings) {
            offsets += data.size()
            data.u16(s.length)
            for (ch in s) data.u16(ch.code)
            data.u16(0)
        }
        while (data.size() % 4 != 0) data.out.write(0)
        val headerSize = 28
        val stringsStart = headerSize + 4 * strings.size
        val pool = Le()
        pool.u16(0x0001); pool.u16(headerSize); pool.u32(stringsStart + data.size())
        pool.u32(strings.size); pool.u32(0)          // stringCount, styleCount
        pool.u32(0)                                   // flags: UTF-16
        pool.u32(stringsStart); pool.u32(0)
        for (o in offsets) pool.u32(o)
        pool.bytes(data.toByteArray())
        return pool.toByteArray()
    }

    /** Ta sama treść w zwykłym tekście (dla launcherów czytających assets/). */
    fun text(root: String, children: List<Node>): ByteArray {
        fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;")
            .replace("<", "&lt;").replace(">", "&gt;")
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<$root>\n")
        for (c in children) {
            sb.append("    <").append(c.name)
            for ((k, v) in c.attrs) sb.append(' ').append(k).append("=\"").append(esc(v)).append('"')
            sb.append(" />\n")
        }
        sb.append("</$root>\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }
}
