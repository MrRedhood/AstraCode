package com.astracode.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReleaseSignerTest {
    @Test public void roundTripAndVerify() throws Exception {
        File temp = Files.createTempDirectory("signing").toFile();
        String password = UUID.randomUUID().toString();
        File jdk = new File(System.getProperty("java.home"));
        File input = new File(temp,"input.aab"), signed = new File(temp,"output.aab");
        try {
            byte[] store;
            try (ReleaseSigner signer = new ReleaseSigner(temp,jdk,null,Collections.emptyMap(),"upload")) {
                store = signer.create(password);
            }
            try (ReleaseSigner signer = new ReleaseSigner(temp,jdk,null,Collections.emptyMap(),"upload")) {
                assertThrows(IOException.class, () -> signer.load(store,"incorrect"));
                assertThrows(IOException.class, () -> ReleaseSigner.decodeBackup(new byte[]{-1,0,1}));
                assertArrayEquals(store,ReleaseSigner.decodeBackup(store));
                byte[] der = signer.load(ReleaseSigner.decodeBackup(Base64.getMimeEncoder().encode(store)),password);
                assertTrue(ReleaseSigner.identity(der).contains("Base64 key hash"));
                try (JarOutputStream output = new JarOutputStream(new FileOutputStream(input))) {
                    for (String path : new String[]{"BundleConfig.pb","base/manifest/AndroidManifest.xml"}) {
                        output.putNextEntry(new JarEntry(path));
                        output.write(1);
                        output.closeEntry();
                    }
                }
                signer.sign(input,signed,password,true);
                try (JarFile file = new JarFile(signed,true)) {
                    JarEntry entry = file.getJarEntry("BundleConfig.pb");
                    try (InputStream stream = file.getInputStream(entry)) { while (stream.read()!=-1) {} }
                    assertArrayEquals(der,entry.getCertificates()[0].getEncoded());
                }
                assertThrows(IOException.class, () -> signer.sign(signed,input,password,true));
            }
        } finally {
            signed.delete(); input.delete(); temp.delete();
        }
        assertFalse(temp.exists());
    }
}
