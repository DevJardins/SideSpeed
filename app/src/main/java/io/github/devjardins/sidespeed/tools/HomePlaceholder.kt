package io.github.devjardins.sidespeed.tools

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import io.github.devjardins.sidespeed.home.HomePlaceholderActivity

/**
 * Controls SideSpeed's manifest-disabled Home placeholder activity so Try speed can take
 * the HOME role temporarily without touching any other installed home screen app.
 */
interface HomePlaceholder {
    val component: HomeComponent
    fun isEnabled(): Boolean
    fun setEnabled(enabled: Boolean)
}

/** [HomePlaceholder] backed by [PackageManager.setComponentEnabledSetting] on this app's own component. */
class AndroidHomePlaceholder(context: Context) : HomePlaceholder {
    private val pm: PackageManager = context.packageManager
    private val cls: String = HomePlaceholderActivity::class.java.name
    private val componentName: ComponentName = ComponentName(context.packageName, cls)

    override val component: HomeComponent = HomeComponent(context.packageName, cls)

    override fun isEnabled(): Boolean = try {
        pm.getComponentEnabledSetting(componentName) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } catch (_: Exception) {
        false
    }

    override fun setEnabled(enabled: Boolean) {
        try {
            val state = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            pm.setComponentEnabledSetting(componentName, state, PackageManager.DONT_KILL_APP)
        } catch (_: Exception) {
        }
    }
}
