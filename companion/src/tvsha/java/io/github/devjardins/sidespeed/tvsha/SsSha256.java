package io.github.devjardins.sidespeed.tvsha;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;

/**
 * SHA-256 of stdin, printed the way toybox {@code sha256sum} prints a stdin digest:
 * {@code <64 lowercase hex>  -} and a newline.
 *
 * <p>Android 7 has {@code sha1sum} and not {@code sha256sum}. The companion runs this
 * program only then, the same way the platform {@code content} command runs:
 * {@code CLASSPATH=<jar> app_process /system/bin <this class>}. The jar's only entry is
 * {@code classes.dex}, built from this file. Stdout is file descriptor 1, so the digest
 * stays on the shell's stdout when a runtime redirects {@code System.out} to the log.
 *
 * <p>Rebuild the jar embedded in {@code TvCommands} with JDK 21 and R8:
 *
 * <pre>
 * javac --release 8 -d /tmp/ss-sha/classes companion/src/tvsha/java/io/github/devjardins/sidespeed/tvsha/SsSha256.java
 * java -cp r8.jar com.android.tools.r8.D8 --min-api 24 --lib "$JAVA_HOME" --output /tmp/ss-sha/dex \
 *   /tmp/ss-sha/classes/io/github/devjardins/sidespeed/tvsha/SsSha256.class
 * jar cf ss-sha256.jar -C /tmp/ss-sha/dex classes.dex
 * </pre>
 */
public final class SsSha256 {
    private SsSha256() {}

    public static void main(String[] args) throws Exception {
        byte[] digest = sha256(new FileInputStream(FileDescriptor.in));
        writeSumLine(new FileOutputStream(FileDescriptor.out), digest);
        System.exit(0);
    }

    /** SHA-256 of every byte {@code in} returns. */
    public static byte[] sha256(InputStream in) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[256];
        int n;
        while ((n = in.read(buf)) >= 0) {
            if (n > 0) {
                digest.update(buf, 0, n);
            }
        }
        return digest.digest();
    }

    /** Writes {@code digest} as {@code <hex>  -\n}, matching toybox {@code sha256sum} on stdin. */
    public static void writeSumLine(OutputStream out, byte[] digest) throws Exception {
        byte[] line = new byte[digest.length * 2 + 4];
        int i = 0;
        for (byte b : digest) {
            line[i++] = hex((b >> 4) & 0xf);
            line[i++] = hex(b & 0xf);
        }
        line[i++] = ' ';
        line[i++] = ' ';
        line[i++] = '-';
        line[i] = '\n';
        out.write(line);
        out.flush();
    }

    private static byte hex(int nibble) {
        return (byte) Character.forDigit(nibble, 16);
    }
}
