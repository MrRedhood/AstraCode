package com.astracode.app;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

/** Only trusted JDK / SDK binaries run here. Gradle never receives the password. */
final class ReleaseSigner implements AutoCloseable {
    private final File jdk, apkTool, work, store;
    private final Map<String, String> environment;
    private final String alias;

    ReleaseSigner(File parent, File jdk, File apkTool, Map<String,String> env, String alias) throws IOException {
        if (!alias.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")) throw new IOException("Check the key alias");
        this.alias = alias;
        this.jdk = jdk;
        this.apkTool = apkTool;
        this.environment = env;
        work = Files.createTempDirectory(parent.toPath().toAbsolutePath(), "release-").toFile();
        store = new File(work,"upload.p12");
    }

    private void run(String pass, String name, String... args) throws Exception {
        if (pass.length() < 6 || !pass.matches("[ -~]+")) throw new IOException("Use a printable ASCII keystore password");
        List<String> command = new ArrayList<>();
        command.add(new File(jdk,"bin/" + name).getAbsolutePath());
        Collections.addAll(command,args);
        ProcessBuilder builder = new ProcessBuilder(command).directory(work);
        Map<String,String> env = builder.environment();
        env.clear();
        env.putAll(environment);
        env.put("JAVA_HOME",jdk.getAbsolutePath());
        env.put("HOME",work.getAbsolutePath());
        env.put("ASTRA_PASS",pass);
        File log = new File(work,"tool.log");
        Process child = builder.redirectErrorStream(true).redirectOutput(log).start();
        try {
            child.getOutputStream().close();
            if (!child.waitFor(180,TimeUnit.SECONDS)) throw new IOException(name + " timed out");
            if (child.exitValue() != 0) throw new IOException(name + " failed. Check the JDK, password, alias and unsigned input.");
        } finally {
            if (child.isAlive()) child.destroyForcibly();
            log.delete();
        }
    }
    byte[] create(String pass) throws Exception {
        if (pass.length() < 12) throw new IOException("Choose at least 12 characters");
        run(pass,"keytool","-genkeypair","-alias",alias,"-storetype","PKCS12","-keystore",store.getPath(),
            "-storepass:env","ASTRA_PASS","-keyalg","RSA","-keysize","3072","-validity","10950",
            "-dname","CN=Android Upload, OU=Release");
        return Files.readAllBytes(store.toPath());
    }
    static byte[] decodeBackup(byte[] input) throws IOException {
        if (input.length == 0 || input.length > 1500000) throw new IOException("Select a keystore or Base64 backup");
        // ASN.1 SEQUENCE header (PKCS12) and JKS magic. A Base64 export is ASCII.
        if (input[0] == 0x30 || input[0] == (byte)0xfe) return input;
        try {
            String encoded = new String(input, java.nio.charset.StandardCharsets.US_ASCII);
            return Base64.getDecoder().decode(encoded.replace("\n","").replace("\r","").trim());
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Select a PKCS12, JKS or Base64 keystore backup");
        }
    }
    byte[] load(byte[] key, String pass) throws Exception {
        if (key.length == 0 || key.length > 1048576) throw new IOException("Select a keystore under 1 MiB");
        Files.write(store.toPath(),key);
        File der = new File(work,"public.der");
        run(pass,"keytool","-exportcert","-alias",alias,"-keystore",store.getPath(),"-storepass:env","ASTRA_PASS","-file",der.getPath());
        try (InputStream stream = new FileInputStream(der)) {
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(stream);
            cert.checkValidity();
            return cert.getEncoded();
        }
    }
    static String identity(byte[] der) throws Exception {
        StringBuilder report = new StringBuilder();
        for (String algorithm : new String[]{"SHA-256","SHA-1"}) {
            byte[] hash = MessageDigest.getInstance(algorithm).digest(der);
            report.append(algorithm).append("\n");
            for (int i=0;i<hash.length;i++) report.append(String.format(Locale.US,i==0?"%02X":":%02X",hash[i]));
            report.append("\n");
            if (algorithm.equals("SHA-1")) report.append("Base64 key hash\n").append(Base64.getEncoder().encodeToString(hash));
        }
        return report.toString();
    }
    void sign(File input, File result, String pass, boolean bundle) throws Exception {
        try (ZipFile archive = new ZipFile(input)) {
            if (archive.getEntry(bundle ? "base/manifest/AndroidManifest.xml" : "AndroidManifest.xml") == null ||
                (bundle && archive.getEntry("BundleConfig.pb") == null)) throw new IOException("Invalid Android artifact");
            Enumeration<? extends java.util.zip.ZipEntry> entries = archive.entries();
            Set<String> seen = new HashSet<>();
            while (entries.hasMoreElements()) {
                String path = entries.nextElement().getName();
                if (!seen.add(path) || path.matches("(?i)META-INF/[^/]+\\.(RSA|DSA|EC|SF)"))
                    throw new IOException("Use an unsigned release build without duplicate entries");
            }
        }
        if (bundle) {
            run(pass,"jarsigner","-keystore",store.getPath(),"-storepass:env","ASTRA_PASS",
                "-signedjar",result.getAbsolutePath(),input.getAbsolutePath(),alias);
            run(pass,"jarsigner","-verify","-strict","-keystore",store.getPath(),"-storepass:env",
                "ASTRA_PASS",result.getAbsolutePath(),alias);
        } else {
            if (!apkTool.isFile()) throw new IOException("Install Android SDK build tools first");
            run(pass,"java","-jar",apkTool.getAbsolutePath(),"sign","--ks",store.getPath(),"--ks-key-alias",alias,
                "--ks-pass","env:ASTRA_PASS","--out",result.getAbsolutePath(),input.getAbsolutePath());
            run(pass,"java","-jar",apkTool.getAbsolutePath(),"verify",result.getAbsolutePath());
        }
    }
    @Override public void close() {
        File[] files = work.listFiles();
        if (files != null) for (File f : files) f.delete();
        work.delete();
    }
}
