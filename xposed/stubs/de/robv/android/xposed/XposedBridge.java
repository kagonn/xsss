package de.robv.android.xposed;

/** Compile-time stub of the Xposed API (not bundled). */
public final class XposedBridge {

    private XposedBridge() {
    }

    public static void log(String text) {
    }

    public static void log(Throwable t) {
    }

    public static int getXposedVersion() {
        return 0;
    }

    public static java.util.Set<XC_MethodHook.Unhook> hookAllConstructors(
            Class<?> hookClass, XC_MethodHook callback) {
        return new java.util.HashSet<XC_MethodHook.Unhook>();
    }
}
