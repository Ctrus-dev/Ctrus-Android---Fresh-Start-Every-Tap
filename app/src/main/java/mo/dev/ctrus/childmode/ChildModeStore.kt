package mo.dev.ctrus.childmode

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import mo.dev.ctrus.R
import mo.dev.ctrus.util.TrustedClock
import java.util.UUID

/** Spec Part B, section 3: the whole phone is in one mode, chosen on first launch. */
enum class AppMode { NORMAL, CHILD }

/**
 * One of the parents' Ctrus — the master key for every profile in Child Mode. Recognised by its
 * [uid] only (lowercase hex): a URL can be copied onto any tag.
 */
@Serializable
data class ParentTag(val uid: String, val url: String? = null, val label: String)

/** The optional child's Ctrus on a profile. Starts sessions; ends them only when the profile allows it. */
@Serializable
data class ChildTag(val uid: String, val url: String? = null)

@Serializable
data class TamperLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val type: Kind,
    /** Epoch millis. */
    val at: Long,
    /** `clockChanged`: how far the date moved away from real time, in seconds; negative when moved back. */
    val dateShift: Long? = null,
    /** `pinLockout`: how long entering the parent code was locked for, in seconds. */
    val lockDuration: Long? = null,
    /** The profile whose session was running at the time. */
    val activeProfileName: String? = null,
) {
    @Serializable
    enum class Kind(
        /** The log's title, in Title Case (iOS 48ba661). */
        @StringRes val titleRes: Int,
        @StringRes val explanationRes: Int,
        /** Home's pill, written as a sentence; every permission shares one. */
        @StringRes val pillTitleRes: Int,
        /** Grouped in the log under "Some Permissions May Have Been Turned Off". */
        val isPermission: Boolean,
    ) {
        @SerialName("permissionRevoked") PERMISSION_REVOKED(
            R.string.tamper_title_permission_revoked, R.string.tamper_permission_revoked_explanation, R.string.tamper_permission_revoked, true,
        ),
        @SerialName("appStopped") APP_STOPPED(
            R.string.tamper_title_app_stopped, R.string.tamper_app_stopped_explanation, R.string.tamper_app_stopped, false,
        ),
        @SerialName("clockChanged") CLOCK_CHANGED(
            R.string.tamper_title_clock_changed, R.string.tamper_clock_changed_explanation, R.string.tamper_clock_changed, false,
        ),
        @SerialName("pinLockout") PIN_LOCKOUT(
            R.string.tamper_title_pin_lockout, R.string.tamper_pin_lockout_explanation, R.string.tamper_pin_lockout, false,
        ),
        // Alarm mode's own permissions (iOS 960eb15: alarm access, Live Activities, Time Sensitive
        // notifications). Android's counterparts: "Alarms & reminders" (which every scheduled start
        // needs here), showing on the lock screen (full-screen notifications, and MIUI's "Show on
        // Lock screen"), and notifications.
        @SerialName("alarmAccessRevoked") ALARM_ACCESS_REVOKED(
            R.string.tamper_title_alarm_access_revoked, R.string.tamper_alarm_access_revoked_explanation, R.string.tamper_permission_revoked, true,
        ),
        @SerialName("lockScreenAlarmTurnedOff") LOCK_SCREEN_ALARM_TURNED_OFF(
            R.string.tamper_title_lock_screen_alarm_off, R.string.tamper_lock_screen_alarm_off_explanation, R.string.tamper_permission_revoked, true,
        ),
        @SerialName("notificationsTurnedOff") NOTIFICATIONS_TURNED_OFF(
            R.string.tamper_title_notifications_off, R.string.tamper_notifications_off_explanation, R.string.tamper_permission_revoked, true,
        ),
    }
}

/**
 * Port of iOS's ChildModeStore: the app mode, the parents' Ctrus and the attempt log, read
 * synchronously (the accessibility service and the alarm receivers need them without a
 * coroutine) and also exposed as flows for the UI. The parent code and recovery key aren't here —
 * see [ParentCredentials].
 */
object ChildModeStore {
    const val MAX_TAMPER_LOG_ENTRIES = 50

    private const val KEY_APP_MODE = "appMode"
    private const val KEY_PARENT_TAGS = "parentTags"
    private const val KEY_TAMPER_LOG = "tamperLog"
    private const val KEY_TAMPER_LOG_UNSEEN = "tamperLogUnseen"
    private const val KEY_UNSEEN_TAMPER_ENTRY_IDS = "unseenTamperEntryIds"
    private const val KEY_LAST_KNOWN_ALARM_ACCESS = "lastKnownAlarmAccess"
    private const val KEY_LAST_KNOWN_LOCK_SCREEN_ALARM = "lastKnownLockScreenAlarm"
    private const val KEY_LAST_KNOWN_NOTIFICATIONS = "lastKnownNotifications"

    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var prefs: SharedPreferences
    private lateinit var clockWatch: TrustedClock

    private val _appMode = MutableStateFlow(AppMode.NORMAL)
    val appModeFlow: StateFlow<AppMode> = _appMode

    private val _parentTags = MutableStateFlow<List<ParentTag>>(emptyList())
    val parentTagsFlow: StateFlow<List<ParentTag>> = _parentTags

    private val _tamperLog = MutableStateFlow<List<TamperLogEntry>>(emptyList())
    val tamperLogFlow: StateFlow<List<TamperLogEntry>> = _tamperLog

    private val _tamperLogUnseen = MutableStateFlow(false)
    val tamperLogUnseenFlow: StateFlow<Boolean> = _tamperLogUnseen

    fun init(context: Context) {
        prefs = context.getSharedPreferences("mo.dev.ctrus.child_mode", Context.MODE_PRIVATE)
        // A single watcher reads the clock only to spot date changes, so one change is logged
        // once rather than by every feature that later notices it.
        clockWatch = TrustedClock("clockWatch", TrustedClock.SharedPreferencesStore(context), bootSession = TrustedClock.bootCount(context))
        _appMode.value = if (prefs.getString(KEY_APP_MODE, null) == "child") AppMode.CHILD else AppMode.NORMAL
        _parentTags.value = decode(KEY_PARENT_TAGS, ListSerializer(ParentTag.serializer()))
        _tamperLog.value = decode(KEY_TAMPER_LOG, ListSerializer(TamperLogEntry.serializer()))
        _tamperLogUnseen.value = prefs.getBoolean(KEY_TAMPER_LOG_UNSEEN, false)
    }

    var appMode: AppMode
        get() = _appMode.value
        set(value) {
            prefs.edit().putString(KEY_APP_MODE, if (value == AppMode.CHILD) "child" else "normal").commit()
            _appMode.value = value
        }

    val isChildMode: Boolean get() = appMode == AppMode.CHILD

    var parentTags: List<ParentTag>
        get() = _parentTags.value
        set(value) {
            prefs.edit().putString(KEY_PARENT_TAGS, json.encodeToString(ListSerializer(ParentTag.serializer()), value)).commit()
            _parentTags.value = value
        }

    var tamperLog: List<TamperLogEntry>
        get() = _tamperLog.value
        set(value) {
            prefs.edit().putString(KEY_TAMPER_LOG, json.encodeToString(ListSerializer(TamperLogEntry.serializer()), value)).commit()
            _tamperLog.value = value
        }

    var tamperLogUnseen: Boolean
        get() = _tamperLogUnseen.value
        set(value) {
            prefs.edit().putBoolean(KEY_TAMPER_LOG_UNSEEN, value).apply {
                if (!value) remove(KEY_UNSEEN_TAMPER_ENTRY_IDS)
            }.commit()
            _tamperLogUnseen.value = value
        }

    private var unseenTamperEntryIds: List<String>
        get() = prefs.getString(KEY_UNSEEN_TAMPER_ENTRY_IDS, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        set(value) { prefs.edit().putString(KEY_UNSEEN_TAMPER_ENTRY_IDS, value.joinToString(",")).commit() }

    /** Entries logged since the parents last opened the log, oldest first (iOS 48ba661). */
    fun unseenTamperEntries(log: List<TamperLogEntry> = tamperLog, unseen: Boolean = tamperLogUnseen): List<TamperLogEntry> {
        if (!isChildMode || !unseen) return emptyList()
        val ids = unseenTamperEntryIds.toSet()
        // Logged before the ids were kept: only the latest is known to be new.
        if (ids.isEmpty()) return listOfNotNull(log.lastOrNull())
        return log.filter { it.id in ids }
    }

    /** Lowercase hex with no separators, the one format both apps compare in. */
    fun normalizedUid(uid: String): String = uid.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }

    fun isParentTag(uid: String): Boolean {
        val normalized = normalizedUid(uid)
        return parentTags.any { normalizedUid(it.uid) == normalized }
    }

    /** "Parents' Ctrus N", with the first number not already taken. */
    fun nextParentTagLabel(tags: List<ParentTag>, labelFor: (Int) -> String): String {
        val used = tags.map { it.label }.toSet()
        val number = (1..tags.size + 1).first { labelFor(it) !in used }
        return labelFor(number)
    }

    @Synchronized
    fun logTamper(
        kind: TamperLogEntry.Kind,
        at: Long = System.currentTimeMillis(),
        dateShiftSeconds: Long? = null,
        lockDurationSeconds: Long? = null,
    ) {
        if (!isChildMode) return
        val activeProfileName = mo.dev.ctrus.blocking.BlockingStateHolder.state.value
            .takeIf { it.isBlocking }?.profileName?.takeIf { it.isNotEmpty() }
        val entry = TamperLogEntry(
            type = kind,
            at = at,
            dateShift = dateShiftSeconds,
            lockDuration = lockDurationSeconds,
            activeProfileName = activeProfileName,
        )
        tamperLog = (tamperLog + entry).takeLast(MAX_TAMPER_LOG_ENTRIES)
        unseenTamperEntryIds = (unseenTamperEntryIds + entry.id).takeLast(MAX_TAMPER_LOG_ENTRIES)
        tamperLogUnseen = true
    }

    /**
     * Logs the alarms' permissions being turned off (iOS `notePermissions`), once each time one
     * goes from on to off — only noticed when the app is opened. Off while nothing depends on it
     * (no scheduled profile for "Alarms & reminders", no Alarm mode profile for the rest) isn't
     * logged. Called through [PermissionWatch.refresh].
     */
    @Synchronized
    fun notePermissions(
        alarmAccess: Boolean,
        lockScreenAlarm: Boolean,
        notifications: Boolean,
        hasScheduledProfiles: Boolean,
        hasAlarmProfiles: Boolean,
    ) {
        fun note(key: String, isOn: Boolean, matters: Boolean, kind: TamperLogEntry.Kind) {
            val wasOn = if (prefs.contains(key)) prefs.getBoolean(key, true) else null
            if (matters && wasOn == true && !isOn) logTamper(kind)
            prefs.edit().putBoolean(key, isOn).apply()
        }
        note(KEY_LAST_KNOWN_ALARM_ACCESS, alarmAccess, hasScheduledProfiles, TamperLogEntry.Kind.ALARM_ACCESS_REVOKED)
        note(KEY_LAST_KNOWN_LOCK_SCREEN_ALARM, lockScreenAlarm, hasAlarmProfiles, TamperLogEntry.Kind.LOCK_SCREEN_ALARM_TURNED_OFF)
        note(KEY_LAST_KNOWN_NOTIFICATIONS, notifications, hasAlarmProfiles, TamperLogEntry.Kind.NOTIFICATIONS_TURNED_OFF)
    }

    /**
     * Something still off with no entry left for it — the log was cleared, or it was off before
     * Child Mode — gets one, so the log always has the button to turn it back on (iOS 48ba661).
     */
    @Synchronized
    fun logIfMissing(kind: TamperLogEntry.Kind) {
        if (!isChildMode || tamperLog.any { it.type == kind }) return
        logTamper(kind)
    }

    fun checkForClockChange() {
        val reading = clockWatch.read()
        if (reading.clockJumped) logTamper(TamperLogEntry.Kind.CLOCK_CHANGED, dateShiftSeconds = reading.dateShiftMillis / 1000)
    }

    fun clearChildModeData() {
        appMode = AppMode.NORMAL
        parentTags = emptyList()
        tamperLog = emptyList()
        tamperLogUnseen = false
    }

    private fun <T> decode(key: String, serializer: kotlinx.serialization.KSerializer<List<T>>): List<T> =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
}
