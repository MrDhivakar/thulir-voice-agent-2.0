package online.dhiva404.thulirai.helper

// Adapted from OpenLine (MIT, Copyright (c) 2026 Manohar-k-Reddy and OpenLine contributors).
// See THIRD_PARTY_NOTICES.md.

import android.annotation.TargetApi
import android.app.Application
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Looper
import android.os.Process

/**
 * A bare `app_process` has no Application, and audioserver rejects clients whose attribution
 * package does not match the UID, so a minimal Application reporting the shell (or root) identity
 * is installed, the same workaround scrcpy uses.
 */
internal object HelperRuntime {
    fun install(): Context {
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        val pkg = if (Process.myUid() == 0) "root" else "com.android.shell"
        val atClass = Class.forName("android.app.ActivityThread")
        var thread = atClass.getMethod("currentActivityThread").invoke(null)
        if (thread == null) {
            thread = atClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            atClass.field("sCurrentActivityThread").set(null, thread)
            atClass.field("mSystemThread").setBoolean(thread, true)
        }
        val system = atClass.getDeclaredMethod("getSystemContext").invoke(thread) as Context
        val ctx = IdentityContext(system, pkg)
        if (atClass.getMethod("currentApplication").invoke(null) == null) {
            if (atClass.field("mBoundApplication").get(thread) == null) {
                val bindClass = Class.forName("android.app.ActivityThread\$AppBindData")
                val bind = bindClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                bindClass.field("appInfo").set(bind, android.content.pm.ApplicationInfo().apply { packageName = pkg })
                atClass.field("mBoundApplication").set(thread, bind)
            }
            val app = Application()
            ContextWrapper::class.java.field("mBase").set(app, ctx)
            atClass.field("mInitialApplication").set(thread, app)
        }
        return ctx
    }

    private fun Class<*>.field(name: String) = getDeclaredField(name).apply { isAccessible = true }

    private class IdentityContext(base: Context, private val pkg: String) : ContextWrapper(base) {
        override fun getPackageName(): String = pkg
        override fun getOpPackageName(): String = pkg
        @TargetApi(Build.VERSION_CODES.S)
        override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(Process.myUid()).setPackageName(pkg).build()
        override fun getApplicationContext(): Context = this
    }
}
