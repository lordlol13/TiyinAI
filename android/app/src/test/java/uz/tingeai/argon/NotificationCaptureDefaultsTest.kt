package uz.tingeai.argon

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import uz.tingeai.argon.notifications.NotificationCaptureStore

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationCaptureDefaultsTest {

    @Test
    fun captureAllAppsIsOffUntilTheUserOptsIn() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("argon_notification_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        assertFalse(NotificationCaptureStore.isCaptureAllAppsEnabled(app))

        NotificationCaptureStore.setCaptureAllAppsEnabled(app, true)
        assertTrue(NotificationCaptureStore.isCaptureAllAppsEnabled(app))

        NotificationCaptureStore.setCaptureAllAppsEnabled(app, false)
        assertFalse(NotificationCaptureStore.isCaptureAllAppsEnabled(app))
    }
}
