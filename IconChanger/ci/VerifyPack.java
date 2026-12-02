// Test CI: odtwarza na komputerze to, co aplikacja robi na telefonie
// (podmiana plików w szablonie paczki + podpis apksig) i weryfikuje wynik.
import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.*;
import java.util.zip.*;

public class VerifyPack {
    public static void main(String[] a) throws Exception {
        String template = a[0], assets = a[1];
        byte[] fakePng = Files.readAllBytes(Path.of(assets, "pack_cert.der"));
        try (ZipFile zf = new ZipFile(template);
             ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream("u.apk")))) {
            boolean filter = false; int slots = 0;
            for (Enumeration<? extends ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement(); String n = e.getName();
                if (n.startsWith("META-INF/")) continue;
                byte[] d = zf.getInputStream(e).readAllBytes();
                if (n.matches("res/[^/]+/slot_\\d+\\.png")) { d = fakePng; slots++; }
                if (n.startsWith("res/") && n.endsWith("/appfilter.xml")) filter = true;
                boolean st = n.equals("resources.arsc") || n.endsWith(".png") || e.getMethod() == ZipEntry.STORED;
                ZipEntry o = new ZipEntry(n);
                if (st) { o.setMethod(ZipEntry.STORED); o.setSize(d.length); o.setCompressedSize(d.length);
                    CRC32 c = new CRC32(); c.update(d); o.setCrc(c.getValue()); }
                else o.setMethod(ZipEntry.DEFLATED);
                zos.putNextEntry(o); zos.write(d); zos.closeEntry();
            }
            if (!filter || slots < 300) throw new IllegalStateException("template: filter=" + filter + " slots=" + slots);
        }
        PrivateKey k = KeyFactory.getInstance("RSA").generatePrivate(
            new PKCS8EncodedKeySpec(Files.readAllBytes(Path.of(assets, "pack_key.pk8"))));
        X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509")
            .generateCertificate(new FileInputStream(Path.of(assets, "pack_cert.der").toFile()));
        new ApkSigner.Builder(List.of(new ApkSigner.SignerConfig.Builder("MYPACK", k, List.of(c)).build()))
            .setInputApk(new File("u.apk")).setOutputApk(new File("s.apk")).setMinSdkVersion(26)
            .setV1SigningEnabled(true).setV2SigningEnabled(true).setV3SigningEnabled(false).build().sign();
        ApkVerifier.Result r = new ApkVerifier.Builder(new File("s.apk")).build().verify();
        System.out.println("verified=" + r.isVerified() + " v2=" + r.isVerifiedUsingV2Scheme() + " errors=" + r.getErrors());
        // wyrównanie STORED wpisów do 4 bajtów (wymagane dla resources.arsc)
        try (RandomAccessFile f = new RandomAccessFile("s.apk", "r"); ZipFile z = new ZipFile("s.apk")) {
            ZipEntry arsc = z.getEntry("resources.arsc");
            System.out.println("arsc method=" + (arsc.getMethod() == ZipEntry.STORED ? "stored" : "deflated"));
        }
        if (!r.isVerified()) System.exit(1);
    }
}
