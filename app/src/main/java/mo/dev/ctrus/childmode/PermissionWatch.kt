package mo.dev.ctrus.childmode

import android.content.Context
import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import mo.dev.ctrus.data.BlockedProfileEntity
import mo.dev.ctrus.permissions.AccessibilityPermissionUtil
import mo.dev.ctrus.permissions.AlarmPermissionUtil
import mo.dev.ctrus.permissions.ExactAlarmPermissionUtil
import mo.dev.ctrus.permissions.XiaomiLockScreenUtil
import mo.dev.ctrus.strategy.StrategyIds

/**
 * What Child Mode's attempt log reports as turned off, and how to turn each back on (iOS
 * 5db26b4/48ba661, where AlertsManager's alerts play this part). Read on every app resume:
 * - the Accessibility service ([TamperLogEntry.Kind.PERMISSION_REVOKED]);
 * - "Alarms & reminders", while a profile starts on a schedule ([TamperLogEntry.Kind.ALARM_ACCESS_REVOKED]);
 * - and, while there's an Alarm mode profile, showing the alarm on the lock screen and notifications.
 */
object PermissionWatch {
    private val _stillOff = MutableStateFlow<Set<TamperLogEntry.Kind>>(emptySet())
    /** What's off right now and something depends on; empty outside Child Mode. */
    val stillOff: StateFlow<Set<TamperLogEntry.Kind>> = _stillOff

    /**
     * Logs what went from on to off, gives anything still off with no entry left one again (the
     * log was cleared, or it was off before Child Mode), and updates [stillOff]. Accessibility
     * going off is logged by the caller, which also hears it from the service itself.
     */
    fun refresh(context: Context, profiles: List<BlockedProfileEntity>) {
        val hasScheduledProfiles = profiles.any { it.blockingStrategyId in StrategyIds.SCHEDULED_IDS && it.schedule?.isActive == true }
        val hasAlarmProfiles = profiles.any { it.blockingStrategyId == StrategyIds.ALARM && it.schedule?.isActive == true }
        val alarmAccess = ExactAlarmPermissionUtil.isGranted(context)
        val lockScreenAlarm = AlarmPermissionUtil.fullScreenAllowed(context) && XiaomiLockScreenUtil.isGranted(context)
        val notifications = AlarmPermissionUtil.notificationsAllowed(context)

        ChildModeStore.notePermissions(
            alarmAccess = alarmAccess,
            lockScreenAlarm = lockScreenAlarm,
            notifications = notifications,
            hasScheduledProfiles = hasScheduledProfiles,
            hasAlarmProfiles = hasAlarmProfiles,
        )

        val off = buildSet {
            if (!AccessibilityPermissionUtil.isEnabled(context)) add(TamperLogEntry.Kind.PERMISSION_REVOKED)
            if (hasScheduledProfiles && !alarmAccess) add(TamperLogEntry.Kind.ALARM_ACCESS_REVOKED)
            if (hasAlarmProfiles && !lockScreenAlarm) add(TamperLogEntry.Kind.LOCK_SCREEN_ALARM_TURNED_OFF)
            if (hasAlarmProfiles && !notifications) add(TamperLogEntry.Kind.NOTIFICATIONS_TURNED_OFF)
        }.takeIf { ChildModeStore.isChildMode }.orEmpty()
        off.forEach(ChildModeStore::logIfMissing)
        _stillOff.value = off
    }

    /**
     * Opens where [kind] is turned back on. Accessibility goes through the disclosure first, so
     * it's left to the caller ([needsDisclosure]).
     */
    fun turnBackOn(context: Context, kind: TamperLogEntry.Kind) {
        when (kind) {
            TamperLogEntry.Kind.PERMISSION_REVOKED ->
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            TamperLogEntry.Kind.ALARM_ACCESS_REVOKED -> ExactAlarmPermissionUtil.request(context)
            TamperLogEntry.Kind.LOCK_SCREEN_ALARM_TURNED_OFF ->
                if (!AlarmPermissionUtil.fullScreenAllowed(context)) AlarmPermissionUtil.openFullScreenSettings(context)
                else XiaomiLockScreenUtil.request(context)
            TamperLogEntry.Kind.NOTIFICATIONS_TURNED_OFF -> AlarmPermissionUtil.openNotificationSettings(context)
            else -> Unit
        }
    }

    fun needsDisclosure(kind: TamperLogEntry.Kind): Boolean = kind == TamperLogEntry.Kind.PERMISSION_REVOKED
}
