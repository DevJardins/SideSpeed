package android.os;

/** Compose tracing is a no-op when its runtime runs in a JVM unit test. */
public final class Trace {
    private Trace() {}

    public static void beginSection(String name) {}

    public static void endSection() {}
}
