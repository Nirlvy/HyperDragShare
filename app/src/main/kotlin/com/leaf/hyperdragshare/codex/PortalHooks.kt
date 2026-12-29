package com.leaf.hyperdragshare.codex

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.concurrent.atomic.AtomicBoolean

/** The host only reports its version and yields a duplicate card for an already claimed hold. */
internal object PortalHooks {
    private const val TAG = "DragShare/Taplus"
    private const val SERVICE_CLASS =
        "com.miui.contentextension.services.TextContentExtensionService"
    private const val BASE_FLOAT_CLASS =
        "com.miui.contentextension.text.floatview.BaseFloatView"

    @SuppressLint("StaticFieldLeak") // Only the portal Application is retained.
    @Volatile
    private var portalApplication: Context? = null
    private val reporting = AtomicBoolean()

    fun install(module: XposedInterface, classLoader: ClassLoader) {
        try {
            val addCard = PortalReflect.requireMethod(
                PortalReflect.requireClass(BASE_FLOAT_CLASS, classLoader), "addToWindow",
            )
            module.hook(addCard).intercept(Hooker { chain ->
                val claimed = try {
                    portalApplication?.let(PortalCardGuard::shouldSkip) == true
                } catch (_: Throwable) {
                    // The module provider may be unavailable, disabled or from an older build.
                    false
                }
                if (claimed) null else chain.proceed()
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to install duplicate card hook", error)
            return
        }

        // The activity process need not create the text service. A late injection can instead
        // attach when the service starts. Neither path hooks recognition, input or cancellation.
        try {
            val create = PortalReflect.requireMethod(
                PortalReflect.requireClass("android.app.Instrumentation", classLoader),
                "callApplicationOnCreate",
                Application::class.java,
            )
            module.hook(create).intercept(Hooker { chain ->
                val result = chain.proceed()
                attach(chain.args.firstOrNull() as? Application)
                result
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to install application hook", error)
        }
        try {
            val create = PortalReflect.requireMethod(
                PortalReflect.requireClass(SERVICE_CLASS, classLoader), "onCreate",
            )
            module.hook(create).intercept(Hooker { chain ->
                val result = chain.proceed()
                attach(chain.thisObject as? Context)
                result
            })
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to install service fallback", error)
        }
    }

    @Synchronized
    private fun attach(context: Context?) {
        if (portalApplication != null || context == null) return
        try {
            val app = context.applicationContext ?: (context as? Application) ?: return
            if (app.packageName != PORTAL_PACKAGE) return
            portalApplication = app
            report(app)
            // Re-checks report only version and pid. This observer must outlive the text service.
            if (Application.getProcessName() == PORTAL_PACKAGE) {
                val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = report(app)
                }
                app.contentResolver.registerContentObserver(DragShareSettings.settingsUri(), false, observer)
            }
        } catch (error: Throwable) {
            DragShareLog.w(TAG, "unable to attach portal application", error)
        }
    }

    private fun report(app: Context) {
        if (!reporting.compareAndSet(false, true)) return
        Thread({
            try {
                ModuleActivation.reportInjected(app)
            } finally {
                reporting.set(false)
            }
        }, "DragShare-PortalActivation").start()
    }
}
