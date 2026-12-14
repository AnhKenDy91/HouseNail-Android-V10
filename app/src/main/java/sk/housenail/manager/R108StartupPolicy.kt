package sk.housenail.manager

/** Cold-start verification never overlaps another account operation.
 * Retrying is read-only and allowed only after a transient connectivity failure. */
internal object R108StartupPolicy {
    fun canVerify(authenticated:Boolean,loginInFlight:Boolean,busy:Boolean):Boolean =
        !authenticated&&!loginInFlight&&!busy

    fun shouldRetry(pending:Boolean,online:Boolean,authenticated:Boolean,loginInFlight:Boolean,
                    busy:Boolean,offlineView:Boolean,now:Long,notBefore:Long):Boolean =
        pending&&online&&!offlineView&&canVerify(authenticated,loginInFlight,busy)&&now>=notBefore

    fun sanitizedTrace(error:Throwable):String = buildString {
        var cause:Throwable?=error
        val seen=java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable,Boolean>())
        var depth=0
        while(cause!=null&&depth<5){
            val item=cause
            if(!seen.add(item))break
            appendLine(item.javaClass.name)
            item.stackTrace.take(32).forEach{frame->
                appendLine("  at "+frame.className+"."+frame.methodName+":"+frame.lineNumber)
            }
            cause=item.cause
            depth++
        }
    }.take(7000)
}

/** The process owns the exception handler, not individual Activity instances.
 * No handler chain or Activity reference is accumulated on recreate(). */
internal object R108StartupCrashRecorder {
    private var installed=false
    @Synchronized fun install(prefs:android.content.SharedPreferences){
        if(installed)return
        val previous=Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler{thread,error->
            try{
                prefs.edit().putString("last_crash",R108StartupPolicy.sanitizedTrace(error)).commit()
            }catch(_:Throwable){}
            if(previous!=null)previous.uncaughtException(thread,error)
            else android.os.Process.killProcess(android.os.Process.myPid())
        }
        installed=true
    }
}
