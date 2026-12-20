package android.os;
/** Host test clock only; not packaged in the app. */
public final class SystemClock { public static long elapsedRealtime(){return System.nanoTime()/1000000;} }
