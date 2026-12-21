package uz.tingeai.argon.ui.web

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uz.tingeai.argon.notifications.ArgonNotificationListenerService
import uz.tingeai.argon.notifications.CapturedNotificationRecord
import uz.tingeai.argon.notifications.NotificationCaptureStore
import uz.tingeai.argon.notifications.OemBackgroundHelper
import uz.tingeai.argon.security.AppLockManager

internal class SystemRoutes(private val ctx: BridgeContext) : BridgeRouteGroup {

    override fun routes(): Map<String, BridgeRouteHandler> = mapOf(
        "/api/security/pin-setup" to ::handlePinSetup,
        "/api/system/permissions" to ::handlePermissions,
        "/api/system/open-notification-access" to ::handleOpenNotificationAccess,
        "/api/system/open-battery-settings" to ::handleOpenBatterySettings,
        "/api/system/open-autostart" to ::handleOpenAutostart,
        "/api/system/capture-all-apps" to ::handleCaptureAllApps,
        "/api/notifications/test-ingest" to ::handleTestIngest,
    )

    private suspend fun handlePinSetup(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        ctx.activity.runOnUiThread { ctx.onRequestPinSetup?.invoke() }
        return 200 to JSONObject().put("ok", true).toString()
    }

    private suspend fun handlePermissions(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "GET")
        val obj = withContext(Dispatchers.IO) { buildSystemPermissionsJson() }
        return 200 to obj.toString()
    }

    private suspend fun handleOpenNotificationAccess(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val opened = OemBackgroundHelper.launchNotificationListenerSettings(ctx.activity)
        return 200 to JSONObject()
            .put("ok", opened)
            .put("permissions", withContext(Dispatchers.IO) { buildSystemPermissionsJson() })
            .toString()
    }

    private suspend fun handleOpenBatterySettings(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val opened = OemBackgroundHelper.launchBatteryOptimizationExemption(ctx.activity)
        return 200 to JSONObject()
            .put("ok", opened)
            .put("permissions", withContext(Dispatchers.IO) { buildSystemPermissionsJson() })
            .toString()
    }

    private suspend fun handleOpenAutostart(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val opened = OemBackgroundHelper.launchOemAutostartSettings(ctx.activity)
        return 200 to JSONObject()
            .put("ok", opened)
            .put("permissions", withContext(Dispatchers.IO) { buildSystemPermissionsJson() })
            .toString()
    }

    private suspend fun handleCaptureAllApps(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        @Suppress("UNUSED_PARAMETER") nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val enabled = body.optBoolean("enabled", true)
        NotificationCaptureStore.setCaptureAllAppsEnabled(ctx.activity, enabled)
        val perms = withContext(Dispatchers.IO) { buildSystemPermissionsJson() }
        return 200 to JSONObject().put("ok", true).put("permissions", perms).toString()
    }

    private suspend fun handleTestIngest(
        method: String,
        @Suppress("UNUSED_PARAMETER") path: String,
        body: JSONObject,
        nowSec: Long,
    ): Pair<Int, String> {
        BridgeJson.requireMethod(method, "POST")
        val pkg = body.optString("package_name", "com.miui.mms").trim().ifEmpty { "com.miui.mms" }
        val title = body.optString("title", "HUMOCARD").trim().ifEmpty { "HUMOCARD" }
        val cards = withContext(Dispatchers.IO) { ctx.core.listUserCards() }
        val defaultLast4 = cards.firstOrNull { it.isDefault }?.cardLast4 ?: cards.firstOrNull()?.cardLast4 ?: "4911"
        val uniqueMin = ((System.currentTimeMillis() / 1000L) % 900L + 100L)
        val rawText = body.optString(
            "text",
            "Pokupka: Karta *$defaultLast4, 24 ${uniqueMin}.00 UZS, KORZINKA TEST, ostatok 1 500 000 UZS",
        ).trim()
        val captureAll = NotificationCaptureStore.isCaptureAllAppsEnabled(ctx.activity)
        val allowlisted = ArgonNotificationListenerService.isAllowedSourcePackageCandidate(
            sourcePackage = pkg,
            title = title,
            bodyTexts = listOf(rawText),
        )
        val passesPackageGate = allowlisted || captureAll
        val hasFinancialText = ArgonNotificationListenerService.hasCandidateFinancialText(rawText)
        val outgoingDebit = if (passesPackageGate && hasFinancialText) {
            ArgonNotificationListenerService.extractOutgoingDebit(
                sourcePackage = pkg,
                title = title,
                rawText = rawText,
                timestampMs = nowSec * 1000L,
            )
        } else {
            null
        }
        val incomingCreditTiyin = if (passesPackageGate && hasFinancialText && outgoingDebit == null) {
            ArgonNotificationListenerService.extractIncomingCreditAmountTiyin(rawText)
        } else {
            null
        }
        val direction: String? = when {
            outgoingDebit != null -> "OUTFLOW"
            incomingCreditTiyin != null -> "INFLOW"
            else -> null
        }
        val parsedAmountTiyin: Long? = outgoingDebit?.amountTiyin ?: incomingCreditTiyin
        val accepted = parsedAmountTiyin != null && parsedAmountTiyin > 0L
        val outcomeCode = when {
            accepted && direction == "OUTFLOW" -> "PARSER_TEST_OUTFLOW"
            accepted && direction == "INFLOW" -> "PARSER_TEST_INFLOW"
            else -> "PARSER_TEST_FILTERED"
        }
        val maskedText = ArgonNotificationListenerService.maskSensitiveNotificationText(rawText)
        NotificationCaptureStore.recordEvent(
            CapturedNotificationRecord(
                id = "dry_${nowSec}_${rawText.hashCode().toUInt()}",
                sourcePackage = pkg,
                title = title,
                maskedText = maskedText,
                outcome = if (accepted) "PARSER_TEST_DRY_RUN" else "PARSER_TEST_FILTERED",
                amountTiyin = if (accepted) parsedAmountTiyin else null,
                timestampSec = nowSec,
            ),
        )
        val result = withContext(Dispatchers.IO) {
            JSONObject()
                .put("ok", accepted)
                .put("dry_run", true)
                .put("persisted", false)
                .put("direction", direction ?: JSONObject.NULL)
                .put("outcome_code", outcomeCode)
                .put("title", title)
                .put("source_package", pkg)
                .put("parsed_amount_tiyin", if (accepted) parsedAmountTiyin else JSONObject.NULL)
                .put("masked_text", maskedText)
                .put(
                    "summary_ru",
                    if (accepted) {
                        "Проверка парсера от $title ($pkg) выполнена в изоляции — история и аналитика не изменены."
                    } else {
                        "Сообщение отфильтровано (проверьте сумму UZS и формат)"
                    },
                )
                .put("permissions", buildSystemPermissionsJson())
                .put("state", BridgeJson.buildWalletStateJson(ctx.core))
        }
        return 200 to result.toString()
    }

    private fun buildSystemPermissionsJson(): JSONObject {
        val recentArr = JSONArray()
        NotificationCaptureStore.recentEvents().forEach { ev ->
            recentArr.put(
                JSONObject()
                    .put("id", ev.id)
                    .put("source_package", ev.sourcePackage)
                    .put("title", ev.title)
                    .put("masked_text", ev.maskedText)
                    .put("outcome", ev.outcome)
                    .put("amount_tiyin", ev.amountTiyin ?: JSONObject.NULL)
                    .put("timestamp_sec", ev.timestampSec),
            )
        }
        val micGranted = ContextCompat.checkSelfPermission(
            ctx.activity,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val camGranted = ContextCompat.checkSelfPermission(
            ctx.activity,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        return JSONObject()
            .put("is_native_android", true)
            .put("notification_access_granted", OemBackgroundHelper.isNotificationListenerEnabled(ctx.activity))
            .put("battery_optimization_ignored", OemBackgroundHelper.isIgnoringBatteryOptimizations(ctx.activity))
            .put("microphone_granted", micGranted)
            .put("camera_granted", camGranted)
            .put("oem_vendor", OemBackgroundHelper.detectOemVendor().name)
            .put("capture_all_apps", NotificationCaptureStore.isCaptureAllAppsEnabled(ctx.activity))
            .put("pin_set", AppLockManager.isPinSet(ctx.activity))
            .put("demo_skipped", AppLockManager.isDemoModeSkipped(ctx.activity))
            .put("recent_notifications", recentArr)
    }
}
