-keep class app.remuxa.mkmedia.MkMediaException {
    public <init>(int, java.lang.String);
}
-keep class app.remuxa.mkmedia.MkMediaNative { *; }
-keep interface app.remuxa.mkmedia.MkMediaNative$ProgressListener {
    public boolean onProgress(long, long);
}
