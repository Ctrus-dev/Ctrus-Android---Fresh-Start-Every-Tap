package mo.dev.ctrus.ui.profile

import mo.dev.ctrus.ui.common.CompactTextField
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import mo.dev.ctrus.data.ProfileSchedule
import mo.dev.ctrus.util.DateFormatters
import java.time.DayOfWeek
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import mo.dev.ctrus.R
import mo.dev.ctrus.childmode.ChildModeStore
import mo.dev.ctrus.blocking.BlockSafetyPolicy
import mo.dev.ctrus.alarm.AlarmSounds
import androidx.compose.foundation.layout.heightIn
import mo.dev.ctrus.data.PhysicalUnblockItem
import mo.dev.ctrus.data.PhysicalUnblockType
import mo.dev.ctrus.nfc.NfcScanController
import mo.dev.ctrus.strategy.BlockingStrategy
import mo.dev.ctrus.ui.common.CtrusTimePickerDialog
import mo.dev.ctrus.ui.common.NfcScanDialog
import mo.dev.ctrus.ui.settings.CustomToggleRow
import mo.dev.ctrus.ui.settings.SettingsDivider
import mo.dev.ctrus.ui.settings.SettingsRow
import mo.dev.ctrus.util.DomainValidator

/**
 * The actual field content for each profile-form section, shared between [ProfileFormScreen]
 * (all sections shown at once, matching BlockedProfileView.swift) and
 * [GuidedProfileCreationScreen] (one section per step, matching
 * GuidedBlockedProfileCreationView.swift's `BlockedProfile*Fields` reuse). Each is
 * self-contained for any section-local state (NFC scan status, the installed-app list, the
 * in-progress domain text field) so both hosts stay simple.
 */

@Composable
fun NameField(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    // Same uniform 16.dp as every SettingsRow/CustomToggleRow, and no extra height of its own
    // (see CompactTextField), so the Name card is as tall as any other single row.
    CompactTextField(
        value = draft.name,
        onValueChange = { onDraftChange(draft.copy(name = it)) },
        placeholder = stringResource(R.string.field_profile_name_placeholder),
        enabled = !disabled,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
    )
}

// RadioButton's default 48dp touch target (way past its own 20dp circle) was stretching this
// row's height, pushing the description below it far away from the title it belongs to.
private val StrategyRadioBoxSize = 24.dp
private val StrategyRadioToTitleGap = 8.dp

@Composable
fun StrategyFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, availableStrategies: List<BlockingStrategy>, disabled: Boolean) {
    availableStrategies.forEachIndexed { index, strategy ->
        if (index > 0) SettingsDivider()
        // Matches SettingsDivider's own 16dp inset — this column had none, so the radio circle
        // started to the left of where the divider above/below it begins.
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides StrategyRadioBoxSize) {
                    RadioButton(
                        selected = strategy.id == draft.strategyId,
                        onClick = { onDraftChange(draft.withStrategy(strategy.id)) },
                        enabled = !disabled,
                    )
                }
                Spacer(Modifier.width(StrategyRadioToTitleGap))
                Text(stringResource(strategy.displayNameRes), style = MaterialTheme.typography.bodyLarge)
            }
            // Tight, matching Device ID's own title-to-subtitle gap — this description is
            // describing the title right above it, not a separate block.
            Spacer(Modifier.height(2.dp))
            // Starts under the radio ball itself now, not indented to the title — the ball is
            // the thing being described just as much as the title text next to it is.
            Text(
                stringResource(strategy.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun AppsFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    var showPicker by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Top matches the app's standard 16.dp card-edge inset (this is the card's first
            // row); bottom stays tight — 2.dp, matching Device ID's own title-to-subtitle gap —
            // since a matching 16.dp there would push the subtitle text far away from the title
            // it describes instead of reading as one group.
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 2.dp)
            .let { if (disabled) it else it.clickable { showPicker = true } },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(if (draft.enableAllowMode) R.string.app_picker_title_allow else R.string.app_picker_title_restrict),
            color = if (disabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
        if (draft.selectedPackages.isEmpty()) stringResource(R.string.app_picker_no_apps_selected) else pluralStringResource(R.plurals.apps_selected_count, draft.selectedPackages.size, draft.selectedPackages.size),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // Matches CustomToggleRow's and SettingsDivider's own 16dp inset — this row and its
        // subtitle had none, so they started to the left of where the divider begins, and the
        // gap down to that divider was 6dp instead of the 16dp every other row/divider gap uses.
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    )
    SettingsDivider()
    CustomToggleRow(
        title = stringResource(R.string.field_allow_only_selected_apps_title),
        description = stringResource(R.string.field_allow_only_selected_apps_desc),
        checked = draft.enableAllowMode,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableAllowMode = it, selectedPackages = emptySet())) },
    )
    SettingsDivider()
    CustomToggleRow(
        title = stringResource(R.string.field_block_websites_in_browser_title),
        description = stringResource(R.string.field_block_websites_in_browser_desc),
        checked = draft.enableBrowserBlocking,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableBrowserBlocking = it)) },
    )

    if (showPicker) {
        AppPickerDialog(
            initialSelectedPackages = draft.selectedPackages,
            allowMode = draft.enableAllowMode,
            onDismiss = { showPicker = false },
            onDone = { packages ->
                onDraftChange(draft.copy(selectedPackages = packages))
                showPicker = false
            },
        )
    }
}

@Composable
fun DomainsFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    var newDomainText by remember { mutableStateOf("") }
    var domainError by remember { mutableStateOf<String?>(null) }
    val domainAlreadyExists = stringResource(R.string.field_domain_already_exists)
    val domainInvalid = stringResource(R.string.field_domain_invalid)
    val domainProtected = stringResource(R.string.field_domain_protected)

    // Same compact layout as Settings' recovery-code row: the row's own 16.dp is the only
    // spacing (see CompactTextField), and "Add" is plain tappable text at the field's size
    // instead of a TextButton, whose 40dp minimum height made the row taller than the rest.
    val canAdd = !disabled && newDomainText.isNotBlank() && draft.domains.size < 50
    Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        CompactTextField(
            value = newDomainText,
            onValueChange = { newDomainText = it; domainError = null },
            placeholder = stringResource(R.string.field_domain_placeholder),
            enabled = !disabled,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.common_add),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = if (canAdd) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clickable(enabled = canAdd) {
                val trimmed = newDomainText.trim().lowercase()
                when {
                    draft.domains.contains(trimmed) -> domainError = domainAlreadyExists
                    !DomainValidator.isValid(trimmed) -> domainError = domainInvalid
                    BlockSafetyPolicy.isProtectedDomain(trimmed) -> domainError = domainProtected
                    else -> {
                        onDraftChange(draft.copy(domains = draft.domains + trimmed))
                        newDomainText = ""
                    }
                }
            },
        )
    }
    domainError?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    }
    if (draft.domains.isNotEmpty()) {
        SettingsDivider()
        draft.domains.forEach { domain ->
            SettingsRow(
                title = domain,
                trailing = {
                    IconButton(onClick = { onDraftChange(draft.copy(domains = draft.domains - domain)) }, enabled = !disabled) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.field_remove_domain_content_description, domain))
                    }
                },
            )
        }
    }
    SettingsDivider()
    CustomToggleRow(
        title = stringResource(R.string.field_allow_only_selected_domains_title),
        description = stringResource(R.string.field_allow_only_selected_domains_desc),
        checked = draft.enableAllowModeDomains,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableAllowModeDomains = it, enableAdultContentBlocking = if (it) false else draft.enableAdultContentBlocking)) },
    )
    SettingsDivider()
    // Port of BlockedProfileFormSections.swift's "Block Adult Websites" toggle, mutually exclusive
    // with "Allow Only Selected Domains" exactly like iOS (allow-mode already blocks every site
    // not on the list). Backed by AdultDomainList instead of Apple's system filter.
    CustomToggleRow(
        title = stringResource(R.string.field_block_adult_websites_title),
        description = stringResource(R.string.field_block_adult_websites_desc),
        checked = draft.enableAdultContentBlocking,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableAdultContentBlocking = it, enableAllowModeDomains = if (it) false else draft.enableAllowModeDomains)) },
    )
}

@Composable
fun PhysicalUnlocksFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, nfcScanController: NfcScanController, disabled: Boolean) {
    if (ChildModeStore.isChildMode) {
        ChildModeProfileTagFields(draft, onDraftChange, nfcScanController, disabled)
        return
    }
    val context = LocalContext.current
    var isScanningTag by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    val scanEmptyError = stringResource(R.string.field_nfc_scan_empty)
    val scanDuplicateError = stringResource(R.string.field_nfc_scan_duplicate)
    val notCtrusError = stringResource(R.string.nfc_not_a_ctrus)

    DisposableEffect(isScanningTag) {
        if (isScanningTag) {
            nfcScanController.startScan { read ->
                val code = read.code
                val normalized = PhysicalUnblockItem.normalizedCodeValue(code, PhysicalUnblockType.NFC)
                val alreadyPresent = draft.physicalUnblockItems.any {
                    PhysicalUnblockItem.normalizedCodeValue(it.codeValue, it.type) == normalized
                }
                when {
                    // Registering one takes a real Ctrus (iOS 9fd42fd); stopping still goes by code.
                    !read.isGenuineCtrus -> scanError = notCtrusError
                    normalized.isEmpty() -> scanError = scanEmptyError
                    alreadyPresent -> scanError = scanDuplicateError
                    else -> {
                        val nextIndex = draft.physicalUnblockItems.size + 1
                        onDraftChange(
                            draft.copy(physicalUnblockItems = draft.physicalUnblockItems + PhysicalUnblockItem(name = context.getString(R.string.tag_default_name, nextIndex), codeValue = normalized)),
                        )
                    }
                }
                isScanningTag = false
            }
        }
        onDispose { nfcScanController.stopScan() }
    }

    if (draft.physicalUnblockItems.isNotEmpty()) {
        draft.physicalUnblockItems.forEachIndexed { index, item ->
            if (index > 0) SettingsDivider()
            SettingsRow(
                title = item.name,
                trailing = {
                    IconButton(
                        onClick = { onDraftChange(draft.copy(physicalUnblockItems = draft.physicalUnblockItems - item)) },
                        enabled = !disabled,
                    ) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.field_remove_tag_content_description, item.name)) }
                },
            )
        }
        SettingsDivider()
    }
    Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        // TextButton otherwise enforces a 48dp minimum touch target on top of its own content
        // padding, which read as a big blank balloon around this short "+ Add Tag" label.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            TextButton(
                enabled = !disabled,
                onClick = { isScanningTag = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) { Text("+ " + stringResource(R.string.field_add_tag)) }
        }
    }

    if (isScanningTag || scanError != null) {
        NfcScanDialog(
            availability = nfcScanController.availability,
            onDismiss = { isScanningTag = false; scanError = null },
            onOpenNfcSettings = { mo.dev.ctrus.nfc.openNfcSettings(context) },
            errorMessage = scanError,
        )
    }
}

/** Short Sunday-first weekday labels, matching Schedule.swift's `Weekday.shortLabel`. */
@androidx.annotation.StringRes
fun DayOfWeek.shortLabelRes(): Int = when (this) {
    DayOfWeek.SUNDAY -> R.string.weekday_short_sunday
    DayOfWeek.MONDAY -> R.string.weekday_short_monday
    DayOfWeek.TUESDAY -> R.string.weekday_short_tuesday
    DayOfWeek.WEDNESDAY -> R.string.weekday_short_wednesday
    DayOfWeek.THURSDAY -> R.string.weekday_short_thursday
    DayOfWeek.FRIDAY -> R.string.weekday_short_friday
    DayOfWeek.SATURDAY -> R.string.weekday_short_saturday
}

private val WeekdayBubbleSize = 42.dp

/**
 * Port of BlockedProfileFormSections.swift's `BlockedProfileScheduleFields`: one row of circular
 * weekday toggles (theme-colored when selected) and a start-time row. No duration since iOS
 * 5db26b4 — see [mo.dev.ctrus.data.ProfileSchedule].
 */
@Composable
fun ScheduleFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    val context = LocalContext.current
    var showTimePicker by remember { mutableStateOf(false) }
    var showEndTimePicker by remember { mutableStateOf(false) }

    // Alarm mode (spec D3.1): "Ring only once" comes first, and hides the days.
    if (draft.useAlarm) {
        CustomToggleRow(
            title = stringResource(R.string.alarm_ring_once_title),
            description = stringResource(R.string.alarm_ring_once_desc),
            checked = draft.isOneTimeAlarm,
            enabled = !disabled,
            onCheckedChange = { onDraftChange(draft.copy(isOneTimeAlarm = it)) },
        )
        SettingsDivider()
    }

    if (!draft.useOneTimeAlarm) {
        Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            ProfileSchedule.DISPLAY_ORDER.forEach { day ->
                val selected = day in draft.scheduleDays
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(WeekdayBubbleSize)
                            .clip(CircleShape)
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f))
                            .let {
                                if (disabled) it else it.clickable {
                                    val days = if (selected) draft.scheduleDays - day else draft.scheduleDays + day
                                    onDraftChange(draft.copy(scheduleDays = days))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(day.shortLabelRes()),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        // The days are when the session starts; the alarm rings the next day when the end time is
        // at or before the start, so this says which days it actually rings on.
        if (draft.useAlarm && draft.scheduleDays.isNotEmpty()) {
            Text(
                stringResource(R.string.alarm_rings_days_at, alarmDaysText(draft), alarmTimeText(draft)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 16.dp),
            )
        }
        SettingsDivider()
    }
    SettingsRow(
        title = stringResource(R.string.field_schedule_start_time),
        onClick = if (disabled) null else ({ showTimePicker = true }),
        trailing = {
            Text(
                DateFormatters.formatTimeOfDay(context, draft.scheduleStartHour, draft.scheduleStartMinute),
                style = MaterialTheme.typography.bodyLarge,
                // Theme colour, like iOS 76d8163.
                color = MaterialTheme.colorScheme.primary,
            )
        },
    )

    SettingsDivider()
    if (draft.useAlarm) {
        AlarmFields(draft, onDraftChange, disabled, onPickEndTime = { showEndTimePicker = true })
    } else if (ChildModeStore.isChildMode) {
        // Schedule mode has no duration (iOS 5db26b4): it runs until the Ctrus is scanned. Child
        // Mode still caps every session at 24 hours, so it says so right here.
        ChildModeSessionLimitNote()
    }

    // A one-time alarm has no later sessions to skip.
    if (!draft.useOneTimeAlarm) {
        SettingsDivider()
        CustomToggleRow(
            title = stringResource(R.string.skip_toggle),
            description = stringResource(R.string.skip_note),
            checked = draft.allowSkip,
            enabled = !disabled,
            onCheckedChange = { onDraftChange(draft.copy(allowSkip = it)) },
        )
    }

    if (showTimePicker) {
        CtrusTimePickerDialog(
            initialHour = draft.scheduleStartHour,
            initialMinute = draft.scheduleStartMinute,
            is24Hour = android.text.format.DateFormat.is24HourFormat(context),
            onDismiss = { showTimePicker = false },
            onConfirm = { hour, minute ->
                onDraftChange(draft.copy(scheduleStartHour = hour, scheduleStartMinute = minute))
                showTimePicker = false
            },
        )
    }
    if (showEndTimePicker) {
        CtrusTimePickerDialog(
            initialHour = draft.alarmHour,
            initialMinute = draft.alarmMinute,
            is24Hour = android.text.format.DateFormat.is24HourFormat(context),
            onDismiss = { showEndTimePicker = false },
            onConfirm = { hour, minute ->
                onDraftChange(draft.copy(alarmHour = hour, alarmMinute = minute))
                showEndTimePicker = false
            },
        )
    }
}

/**
 * Port of `BlockedProfileEndTimeFields` (iOS 5db26b4): Ctrus NFC's optional end time, in its own
 * section once the mode is picked. The session also stops on its own at that time.
 */
@Composable
fun EndTimeFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    val context = LocalContext.current
    var showPicker by remember { mutableStateOf(false) }
    // Two options, one always on: turning either off turns the other on (iOS 4f9e6fc).
    CustomToggleRow(
        title = stringResource(R.string.end_time_only_ctrus),
        description = stringResource(R.string.end_time_only_ctrus_desc),
        checked = !draft.endsAtTime,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(endsAtTime = !it)) },
    )
    SettingsDivider()
    CustomToggleRow(
        title = stringResource(R.string.end_time_toggle),
        description = stringResource(R.string.end_time_toggle_desc),
        checked = draft.endsAtTime,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(endsAtTime = it)) },
    )
    if (draft.endsAtTime) {
        SettingsDivider()
        SettingsRow(
            title = stringResource(R.string.end_time_ends_at),
            onClick = if (disabled) null else ({ showPicker = true }),
            trailing = {
                Text(
                    DateFormatters.formatTimeOfDay(context, draft.endHour, draft.endMinute),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
    }
    if (showPicker) {
        CtrusTimePickerDialog(
            initialHour = draft.endHour,
            initialMinute = draft.endMinute,
            is24Hour = android.text.format.DateFormat.is24HourFormat(context),
            onDismiss = { showPicker = false },
            onConfirm = { hour, minute ->
                onDraftChange(draft.copy(endHour = hour, endMinute = minute))
                showPicker = false
            },
        )
    }
}

/** The review's End Time line: the time, or "With your Ctrus". */
@Composable
fun endTimeSummary(draft: ProfileDraft): String =
    if (draft.endsAtTime) DateFormatters.formatTimeOfDay(LocalContext.current, draft.endHour, draft.endMinute)
    else stringResource(R.string.end_time_with_ctrus)

/** "Mon–Fri" in the phone's language, starting on its first day of the week. */
@Composable
private fun alarmDaysText(draft: ProfileDraft): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val calendarFirst = java.util.Calendar.getInstance(locale).firstDayOfWeek
    // Calendar.SUNDAY = 1 … SATURDAY = 7 → DayOfWeek.SUNDAY = 7, MONDAY = 1 …
    val firstDay = DayOfWeek.of((calendarFirst + 5) % 7 + 1)
    return draft.draftSchedule.alarmDaysText(locale, firstDay)
}

@Composable
private fun alarmTimeText(draft: ProfileDraft): String =
    DateFormatters.formatTimeOfDay(LocalContext.current, draft.alarmHour, draft.alarmMinute)

/**
 * Alarm mode's part of the schedule step (spec D3.1, items 4–8): the end time, the Child Mode
 * note, the sound, and Snooze with its duration.
 */
@Composable
private fun AlarmFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean, onPickEndTime: () -> Unit) {
    SettingsRow(
        title = stringResource(R.string.field_schedule_end_time),
        onClick = if (disabled) null else onPickEndTime,
        trailing = {
            Text(alarmTimeText(draft), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        },
    )
    if (!draft.hasValidAlarmTime) {
        Text(
            stringResource(R.string.alarm_end_time_invalid),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
    }
    if (ChildModeStore.isChildMode) {
        SettingsDivider()
        ChildModeSessionLimitNote()
    }

    SettingsDivider()
    AlarmSoundRow(draft, onDraftChange, disabled)

    SettingsDivider()
    CustomToggleRow(
        title = stringResource(R.string.alarm_snooze),
        description = stringResource(R.string.alarm_snooze_desc),
        checked = draft.enableSnooze,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableSnooze = it)) },
    )
    if (draft.enableSnooze) {
        SettingsDivider()
        SnoozeDurationRow(draft, onDraftChange, disabled)
        SettingsDivider()
        SnoozeLimitRow(draft, onDraftChange, disabled)
    }
}

/** How many times it can be snoozed: 1, 2, 3 or Unlimited (iOS 6b1cb42). */
@Composable
private fun SnoozeLimitRow(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    @Composable
    fun label(limit: Int) =
        if (limit == ProfileSchedule.UNLIMITED_SNOOZES) stringResource(R.string.alarm_snooze_unlimited) else limit.toString()
    SettingsRow(
        title = stringResource(R.string.alarm_snooze_limit),
        onClick = if (disabled) null else ({ expanded = true }),
        trailing = {
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label(draft.snoozeLimit), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = RoundedCornerShape(20.dp)) {
                    ProfileSchedule.AVAILABLE_SNOOZE_LIMITS.forEach { limit ->
                        DropdownMenuItem(
                            text = { Text(label(limit)) },
                            trailingIcon = if (limit == draft.snoozeLimit) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                            onClick = {
                                onDraftChange(draft.copy(snoozeLimit = limit))
                                expanded = false
                            },
                        )
                    }
                }
            }
        },
    )
}

/** A menu rather than a picker, so choosing a sound again still plays it (3 s). */
@Composable
private fun AlarmSoundRow(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    SettingsRow(
        title = stringResource(R.string.alarm_sound_title),
        onClick = if (disabled) null else ({ expanded = true }),
        trailing = {
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(AlarmSounds.titleRes(draft.alarmSound)), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = RoundedCornerShape(20.dp)) {
                    ProfileSchedule.AVAILABLE_SOUNDS.forEach { soundId ->
                        DropdownMenuItem(
                            text = { Text(stringResource(AlarmSounds.titleRes(soundId))) },
                            trailingIcon = if (soundId == draft.alarmSound) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                            onClick = {
                                onDraftChange(draft.copy(alarmSound = soundId))
                                AlarmSounds.preview(context, soundId)
                                expanded = false
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun SnoozeDurationRow(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) =
    MinutesMenuRow(
        title = stringResource(R.string.alarm_snooze_duration),
        selected = draft.snoozeMinutes,
        options = ProfileSchedule.AVAILABLE_SNOOZE_MINUTES,
        disabled = disabled,
        onSelect = { onDraftChange(draft.copy(snoozeMinutes = it)) },
    )

/**
 * A labelled row whose value opens a menu of minute counts — iOS's `HStack { Text; Spacer; Picker(.menu) }`,
 * used for Snooze Duration and Break Duration (iOS 3f83c9f), so the label shows in the guided flow too.
 */
@Composable
private fun MinutesMenuRow(title: String, selected: Int, options: List<Int>, disabled: Boolean, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    SettingsRow(
        title = title,
        onClick = if (disabled) null else ({ expanded = true }),
        trailing = {
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        pluralStringResource(R.plurals.alarm_snooze_minutes, selected, selected),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.heightIn(max = 360.dp),
                ) {
                    options.forEach { minutes ->
                        DropdownMenuItem(
                            text = { Text(pluralStringResource(R.plurals.alarm_snooze_minutes, minutes, minutes)) },
                            trailingIcon = if (minutes == selected) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                            onClick = {
                                onSelect(minutes)
                                expanded = false
                            },
                        )
                    }
                }
            }
        },
    )
}

/**
 * "Su Mo · 9:00" — Schedule.swift's `summaryText`. Alarm mode adds the end time: "Su Mo Tu ·
 * 23:00 → 07:00", or "Once · 23:00 → 07:00" (spec D3.4).
 */
@Composable
fun scheduleSummary(draft: ProfileDraft): String {
    val context = LocalContext.current
    val start = DateFormatters.formatTimeOfDay(context, draft.scheduleStartHour, draft.scheduleStartMinute)
    if (draft.useAlarm) {
        val range = "$start → ${alarmTimeText(draft)}"
        if (draft.useOneTimeAlarm) return stringResource(R.string.alarm_once_summary, range)
        val days = ProfileSchedule.DISPLAY_ORDER.filter { it in draft.scheduleDays }.map { stringResource(it.shortLabelRes()) }
        return days.joinToString(" ") + " · " + range
    }
    val days = ProfileSchedule.DISPLAY_ORDER.filter { it in draft.scheduleDays }.map { stringResource(it.shortLabelRes()) }
    return days.joinToString(" ") + " · " + start
}

/** The review's Snooze line (spec D3.5): "9 minutes", or "Disabled". */
@Composable
fun snoozeSummary(draft: ProfileDraft): String =
    if (draft.enableSnooze) pluralStringResource(R.plurals.alarm_snooze_minutes, draft.snoozeMinutes, draft.snoozeMinutes)
    else stringResource(R.string.alarm_snooze_disabled)

@Composable
fun BreaksFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    CustomToggleRow(
        title = stringResource(R.string.field_allow_timed_breaks_title),
        // Alarm mode says the break doesn't move the alarm (spec D3.3).
        description = stringResource(if (draft.useAlarm) R.string.field_allow_timed_breaks_desc_alarm else R.string.field_allow_timed_breaks_desc),
        checked = draft.enableBreaks,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableBreaks = it)) },
    )
    if (draft.enableBreaks) {
        SettingsDivider()
        MinutesMenuRow(
            title = stringResource(R.string.field_break_duration),
            selected = draft.breakTimeInMinutes,
            options = listOf(5, 10, 15),
            disabled = disabled,
            onSelect = { onDraftChange(draft.copy(breakTimeInMinutes = it)) },
        )
        SettingsDivider()
        CustomToggleRow(
            title = stringResource(R.string.field_allow_multiple_breaks_title),
            description = stringResource(R.string.field_allow_multiple_breaks_desc),
            checked = draft.allowMultipleBreaks,
            enabled = !disabled,
            onCheckedChange = { onDraftChange(draft.copy(allowMultipleBreaks = it)) },
        )
    }
}

/** Matches the delete-button red in ManageProfilesScreen/HomeScreen's EmergencyRed. */
val ProtectionDisclaimerRed = Color(0xFFFF3B30)

/**
 * The "may not work on every Android brand" caption for "Prevent App Deletion", shown inside the
 * card/section right below the toggle it qualifies — only its "Warning" lead-in is colored, the
 * rest reads like any other description text.
 */
@Composable
fun AppDeletionOemDisclaimer(modifier: Modifier = Modifier) {
    val normalColor = MaterialTheme.colorScheme.onSurfaceVariant
    // "Aviso:"/"Warning:" — colon included — is the red label; only the sentence after it (and
    // the space before that sentence) reads in the normal description color.
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = ProtectionDisclaimerRed)) {
            append(stringResource(R.string.field_prevent_app_deletion_oem_disclaimer_prefix))
            append(":")
        }
        withStyle(SpanStyle(color = normalColor)) {
            append(" ")
            append(stringResource(R.string.field_prevent_app_deletion_oem_disclaimer))
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        modifier = modifier,
    )
}

/**
 * "Prevent New App Installs" (`enableBlockAppInstallation`) has no UI here anymore — dropped from
 * both the guided flow and Edit Profile since it's the toggle least likely to hold up, per
 * [AppDeletionOemDisclaimer]. The underlying `ProfileDraft`/entity field is untouched (still
 * plumbed through create/save) so a profile that already had it set from before this change keeps
 * that value; new/edited profiles just can't turn it on anymore.
 */
@Composable
fun SafeguardsFields(draft: ProfileDraft, onDraftChange: (ProfileDraft) -> Unit, disabled: Boolean) {
    CustomToggleRow(
        title = stringResource(R.string.field_prevent_app_deletion_title),
        description = stringResource(R.string.field_prevent_app_deletion_desc),
        checked = draft.enableStrictMode,
        enabled = !disabled,
        onCheckedChange = { onDraftChange(draft.copy(enableStrictMode = it)) },
        // Tighter than this row's usual 16.dp bottom — the disclaimer right below reads as part
        // of the same group, not a separate block with a full card-edge gap before it.
        bottomPadding = 4.dp,
    )
    // Top stays tight too — matches the row's own reduced bottom above — since it's still
    // describing the toggle right above it; bottom matches the app's standard 16.dp card-edge
    // inset (this is the card's last element).
    AppDeletionOemDisclaimer(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp))
}
