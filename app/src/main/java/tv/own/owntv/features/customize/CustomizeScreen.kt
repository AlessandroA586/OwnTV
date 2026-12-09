package tv.own.owntv.features.customize

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.R
import tv.own.owntv.core.customize.MoveKind
import tv.own.owntv.core.customize.SpanSelector
import tv.own.owntv.core.database.entity.ContentOrderEntity
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.features.profiles.PinDialog
import tv.own.owntv.features.settings.PickerDialog
import tv.own.owntv.features.settings.SettingHelp
import tv.own.owntv.features.settings.SettingValue
import tv.own.owntv.features.settings.SettingsViewModel
import tv.own.owntv.features.settings.SpanHelpBlock
import tv.own.owntv.features.settings.StageAction
import tv.own.owntv.features.settings.StageActionColumn
import tv.own.owntv.features.settings.StageFullPage
import tv.own.owntv.features.settings.StageSettingRow
import tv.own.owntv.features.settings.StageSettingsHeading
import tv.own.owntv.features.settings.StageSettingsNote
import tv.own.owntv.features.settings.settingHints
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.TextInputDialog
import tv.own.owntv.ui.components.chNavPaging
import tv.own.owntv.ui.components.jumpLazyListTo
import tv.own.owntv.ui.components.trapVerticalFocusExit
import tv.own.owntv.ui.theme.mpx

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun CustomizeScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val vm: CustomizeViewModel = koinViewModel()
    val section by vm.section.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val allCategories by vm.allCategories.collectAsStateWithLifecycle()
    val hiddenChannels by vm.hiddenChannels.collectAsStateWithLifecycle()
    val hideNewCategories by vm.hideNewCategories.collectAsStateWithLifecycle()
    val currentSort by vm.currentSort.collectAsStateWithLifecycle()
    val visibilityFilter by vm.visibilityFilter.collectAsStateWithLifecycle()
    val rangeAnchorKey by vm.rangeAnchorKey.collectAsStateWithLifecycle()
    val rangeMode by vm.rangeMode.collectAsStateWithLifecycle()
    val rangeEndKey by vm.rangeEndKey.collectAsStateWithLifecycle()
    val rangeSelectedKeys by vm.rangeSelectedKeys.collectAsStateWithLifecycle()
    val pinLock by vm.pinLock.collectAsStateWithLifecycle()
    val selectedCategory by vm.selectedCategory.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<CustomizeCatRow?>(null) }
    var showNewCatPicker by remember { mutableStateOf(false) }
    var showSortPicker by remember { mutableStateOf(false) }
    var showFilterPicker by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showPhoneEditor by remember { mutableStateOf(false) }
    var restoringDefaults by remember { mutableStateOf(false) }
    val restorePlaylist by vm.restorePlaylistName.collectAsStateWithLifecycle()
    val moreFocus = remember { FocusRequester() }
    val phoneFocus = remember { FocusRequester() }
    val actionsFocus = remember { FocusRequester() }
    var rangeEnd by remember { mutableStateOf<CustomizeCatRow?>(null) }
    var creatingCategory by remember { mutableStateOf(false) }
    var deletingCategory by remember { mutableStateOf<CustomizeCatRow?>(null) }
    var editingPin by remember { mutableStateOf<PinEdit?>(null) }
    var checkingPin by remember { mutableStateOf<PinEdit?>(null) }
    var firstPin by remember { mutableStateOf("") }
    var confirmPinStage by remember { mutableStateOf(false) }
    var pinMismatch by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val sortFocus = remember { FocusRequester() }
    val filterFocus = remember { FocusRequester() }
    val newCatPillFocus = remember { FocusRequester() }
    var itemsReturnKey by remember { mutableStateOf<String?>(null) }
    var dialogReturn by tv.own.owntv.ui.components.rememberDialogFocusRestore(
        anyDialogOpen = showNewCatPicker || showSortPicker || showFilterPicker || showMoreMenu ||
            showPhoneEditor || restoringDefaults || renaming != null || creatingCategory ||
            deletingCategory != null || rangeEnd != null || editingPin != null || checkingPin != null,
    )

    val settingsVm: SettingsViewModel = koinViewModel()
    val chNavEnabled by settingsVm.chNavEnabled.collectAsStateWithLifecycle()
    val chNavUpSkip by settingsVm.chNavUpSkip.collectAsStateWithLifecycle()
    val chNavDownSkip by settingsVm.chNavDownSkip.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var listPaneFocused by remember { mutableStateOf(false) }

    LaunchedEffect(section) {
        listState.scrollToItem(0)
    }
    var focusedCatIndex by remember { mutableIntStateOf(0) }
    val rowFocusers = remember { mutableMapOf<String, FocusRequester>() }
    val headerOffset = if (hiddenChannels.isNotEmpty()) hiddenChannels.size + 2 else 0

    LaunchedEffect(Unit) {
        vm.setVisibilityFilter(CustomizeVisibilityFilter.ALL)
        kotlinx.coroutines.delay(60)
        runCatching { firstFocus.requestFocus() }
    }
    LaunchedEffect(selectedCategory, rows) {
        if (selectedCategory == null) {
            val key = itemsReturnKey ?: return@LaunchedEffect
            val index = rows.indexOfFirst { it.key == key }
            if (index >= 0) {
                listState.scrollToItem(headerOffset + index)
                kotlinx.coroutines.delay(80)
                runCatching { rowFocusers[key]?.requestFocus() }
            } else {
                runCatching { firstFocus.requestFocus() }
            }
            itemsReturnKey = null
        }
    }

    BackHandler {
        if (rangeAnchorKey != null) vm.cancelRange()
        else if (selectedCategory != null) vm.closeItems()
        else onBack()
    }

    if (selectedCategory != null) {
        CustomizeItemsScreen(onBack = { vm.closeItems() }, modifier = modifier)
    } else {
        StageFullPage(
            parents = listOf(stringResource(R.string.settings_group_content_metadata)),
            title = stringResource(R.string.settings_customize_title),
            count = "",
            onBack = onBack,
            modifier = modifier,
            handleBack = false,
            toolbar = {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.mpx),
                    verticalArrangement = Arrangement.spacedBy(8.mpx),
                ) {
                    tv.own.owntv.ui.stage.StageSegmented(
                        options = listOf(stringResource(R.string.settings_live_tv), stringResource(R.string.settings_movies), stringResource(R.string.settings_series)),
                        selected = when (section) { MediaType.LIVE -> 0; MediaType.MOVIE -> 1; else -> 2 },
                        onSelect = { vm.selectSection(listOf(MediaType.LIVE, MediaType.MOVIE, MediaType.SERIES)[it]) },
                        modifier = Modifier.focusRequester(firstFocus),
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        stringResource(R.string.setup_from_phone),
                        onClick = { dialogReturn = phoneFocus; showPhoneEditor = true },
                        icon = OwnTVIcon.PHONE,
                        boxed = true,
                        modifier = Modifier.focusRequester(phoneFocus),
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        stringResource(R.string.settings_customize_sort_button, stringResource(if (currentSort == SettingsRepository.SortMode.PLAYLIST) R.string.content_provider else R.string.settings_sort_alpha)),
                        onClick = { dialogReturn = sortFocus; showSortPicker = true },
                        icon = OwnTVIcon.SORT, boxed = true, modifier = Modifier.focusRequester(sortFocus),
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        stringResource(
                            R.string.settings_customize_filter_button,
                            stringResource(
                                when (visibilityFilter) {
                                    CustomizeVisibilityFilter.ALL -> R.string.settings_customize_filter_all
                                    CustomizeVisibilityFilter.VISIBLE -> R.string.settings_customize_filter_visible
                                    CustomizeVisibilityFilter.HIDDEN -> R.string.settings_customize_filter_hidden
                                },
                            ),
                        ),
                        onClick = { dialogReturn = filterFocus; showFilterPicker = true },
                        icon = OwnTVIcon.EYE_OFF, boxed = true, modifier = Modifier.focusRequester(filterFocus),
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        stringResource(R.string.settings_customize_new_category),
                        onClick = { dialogReturn = newCatPillFocus; creatingCategory = true },
                        boxed = true, modifier = Modifier.focusRequester(newCatPillFocus),
                    )
                    tv.own.owntv.ui.stage.StageTool(
                        null, onClick = { dialogReturn = moreFocus; showMoreMenu = true },
                        icon = OwnTVIcon.MORE, boxed = true, modifier = Modifier.focusRequester(moreFocus),
                    )
                }
            },
            list = { pos ->
                Column(pos) {
                    if (rangeAnchorKey != null) {
                        StageSettingRow(
                            icon = OwnTVIcon.LAYERS,
                            title = when {
                                rangeMode == SpanSelector.Mode.HIDE -> stringResource(R.string.settings_customize_range_hide_start)
                                rangeMode == SpanSelector.Mode.RENAME -> stringResource(R.string.settings_customize_range_rename_start)
                                rangeEndKey == null -> stringResource(R.string.settings_customize_range_move_start)
                                else -> pluralStringResource(R.plurals.settings_customize_range_selected, rangeSelectedKeys.size, rangeSelectedKeys.size)
                            },
                            desc = null,
                            value = SettingValue.Action(stringResource(R.string.common_cancel)),
                            onClick = { vm.cancelRange() },
                            marked = true,
                        )
                        Spacer(Modifier.height(6.mpx))
                    }
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(6.mpx),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 40.mpx),
                        modifier = Modifier
                            .fillMaxSize()
                            .trapVerticalFocusExit()
                            .onFocusChanged { listPaneFocused = it.hasFocus }
                            .chNavPaging(
                                enabled = chNavEnabled,
                                upSkip = chNavUpSkip,
                                downSkip = chNavDownSkip,
                                isFocused = { listPaneFocused },
                                lastIndex = { rows.lastIndex },
                                currentTargetIndex = { focusedCatIndex },
                                onJumpToIndex = { idx ->
                                    scope.jumpLazyListTo(listState, headerOffset + idx) {
                                        rows.getOrNull(idx)?.let { rowFocusers[it.key] }?.let { runCatching { it.requestFocus() } }
                                    }
                                },
                            ),
                    ) {
                        if (hiddenChannels.isNotEmpty()) {
                            item {
                                StageSettingsHeading(
                                    stringResource(
                                        when (section) {
                                            MediaType.LIVE -> R.string.settings_customize_hidden_channels
                                            MediaType.MOVIE -> R.string.settings_customize_hidden_movies
                                            else -> R.string.settings_customize_hidden_series
                                        },
                                    ),
                                    hiddenChannels.size, first = true,
                                )
                            }
                            itemsIndexed(
                                hiddenChannels.entries.sortedBy { it.value.lowercase() },
                                key = { _, entry -> "hid:${entry.key}" },
                            ) { hiddenIndex, (key, label) ->
                                val unhide = stringResource(R.string.settings_customize_unhide)
                                StageSettingRow(
                                    icon = OwnTVIcon.EYE_OFF,
                                    title = label.ifBlank { key },
                                    desc = null,
                                    value = SettingValue.Action(unhide),
                                    onClick = { vm.unhideChannel(key) },
                                    help = SettingHelp(label.ifBlank { key }, stringResource(R.string.settings_customize_unhide_description), hints = settingHints(SettingValue.Action(unhide), pinnable = false)),
                                    modifier = if (hiddenIndex == 0) Modifier.upTo(firstFocus) else Modifier,
                                )
                            }
                        }
                        item { StageSettingsHeading(stringResource(R.string.settings_customize_categories), rows.size, first = hiddenChannels.isEmpty()) }

                        if (rows.isEmpty()) {
                            item { StageSettingsNote(stringResource(R.string.settings_customize_empty), null) }
                        }
                        itemsIndexed(rows, key = { _, r -> r.key }) { index, row ->
                            val inMoveRange = rangeAnchorKey != null && rangeMode == SpanSelector.Mode.MOVE
                            val inRenameRange = rangeAnchorKey != null && rangeMode == SpanSelector.Mode.RENAME
                            val isInSpan = row.key in rangeSelectedKeys || renaming?.key == row.key || deletingCategory?.key == row.key
                            CategoryRow(
                                row = row,
                                inRangeMode = rangeAnchorKey != null && rangeMode == SpanSelector.Mode.HIDE,
                                inRenameRange = inRenameRange,
                                isInSpan = isInSpan,
                                focusRequester = remember(row.key) { rowFocusers.getOrPut(row.key) { FocusRequester() } },
                                upFocusRequester = firstFocus.takeIf { index == 0 && hiddenChannels.isEmpty() },
                                actionsFocus = actionsFocus,
                                keepPanel = index == focusedCatIndex,
                                onRowFocused = { focusedCatIndex = index },
                                onMoveUp = { if (inMoveRange) vm.moveRange(row, MoveKind.UP) else vm.move(row, up = true) },
                                onMoveDown = { if (inMoveRange) vm.moveRange(row, MoveKind.DOWN) else vm.move(row, up = false) },
                                onMoveTop = { if (inMoveRange) vm.moveRange(row, MoveKind.TOP) else vm.moveToEdge(row, top = true) },
                                onMoveBottom = { if (inMoveRange) vm.moveRange(row, MoveKind.BOTTOM) else vm.moveToEdge(row, top = false) },
                                onMoveLongPress = { dialogReturn = rowFocusers[row.key]; vm.beginMoveRange(row) },
                                onRename = { dialogReturn = rowFocusers[row.key]; renaming = row },
                                onRenameLongPress = { dialogReturn = rowFocusers[row.key]; vm.beginRenameRange(row) },
                                onPickRenameEnd = {
                                    if (row.key == rangeAnchorKey) {
                                        vm.cancelRange()
                                    } else {
                                        dialogReturn = rowFocusers[row.key]
                                        if (vm.finishRenameRange(row) == null) renaming = row
                                    }
                                },
                                onToggleHidden = { vm.setCategoryHidden(row, !row.hidden) },
                                onHideLongPress = { dialogReturn = rowFocusers[row.key]; vm.beginRange(row) },
                                onPickRangeEnd = {
                                    if (row.key == rangeAnchorKey) vm.cancelRange()
                                    else {
                                        dialogReturn = rowFocusers[row.key]
                                        rangeEnd = row
                                    }
                                },
                                onOpenItems = { itemsReturnKey = row.key; vm.openItems(row) },
                            )
                        }
                    }
                }
            },
        )

        if (showPhoneEditor) {
            PhoneCategoryDialog(
                rows = allCategories,
                onToggleHidden = { key, hidden ->
                    allCategories.firstOrNull { it.key == key }?.let { vm.setCategoryHiddenFromPhone(it, hidden) }
                },
                onRename = { key, newName ->
                    allCategories.firstOrNull { it.key == key }?.let { vm.renameCategoryFromPhone(it, newName) }
                },
                onSetAllHidden = vm::setAllCategoriesHiddenFromPhone,
                onMove = vm::moveCategoryFromPhone,
                onDismiss = { showPhoneEditor = false },
            )
        }

        if (showMoreMenu) {
            PickerDialog(
                title = stringResource(R.string.common_nav_more),
                options = customizeMoreOptions(hideNewCategories, hasPin = pinLock.pin != null),
                selected = "",
                onSelect = { value ->
                    showMoreMenu = false
                    when (value) {
                        "BULK" -> { dialogReturn = moreFocus; vm.bulkRenameAll(autocleanup = false) }
                        "BULK_CLEANUP" -> { dialogReturn = moreFocus; vm.bulkRenameAll(autocleanup = true) }
                        "NEW" -> showNewCatPicker = true
                        "PIN_SET" -> {
                            firstPin = ""; confirmPinStage = false; pinMismatch = false
                            editingPin = PinEdit.SET
                        }
                        "PIN_CHANGE" -> checkingPin = PinEdit.CHANGE
                        "PIN_REMOVE" -> checkingPin = PinEdit.REMOVE
                        CustomizeOption.RESTORE.name -> restoringDefaults = true
                    }
                },
                onDismiss = { showMoreMenu = false },
            )
        }

        if (showNewCatPicker) {
            PickerDialog(
                title = stringResource(R.string.settings_customize_new_category_behavior),
                options = listOf(
                    "SHOW" to stringResource(R.string.settings_customize_behavior_show),
                    "HIDE" to stringResource(R.string.settings_customize_behavior_hide),
                ),
                selected = if (hideNewCategories) "HIDE" else "SHOW",
                onSelect = { value -> vm.setHideNewCategories(value == "HIDE"); showNewCatPicker = false },
                onDismiss = { showNewCatPicker = false },
            )
        }

        if (showSortPicker) {
            PickerDialog(
                title = stringResource(R.string.settings_customize_sort_categories),
                options = listOf(
                    "PLAYLIST" to stringResource(R.string.content_provider),
                    "ALPHA" to stringResource(R.string.settings_sort_alpha),
                ),
                selected = currentSort.name,
                onSelect = { value ->
                    val mode = runCatching { SettingsRepository.SortMode.valueOf(value) }.getOrNull()
                    if (mode != null) vm.setSort(mode)
                    showSortPicker = false
                },
                onDismiss = { showSortPicker = false },
            )
        }

        if (showFilterPicker) {
            PickerDialog(
                title = stringResource(R.string.settings_customize_filter_title),
                options = listOf(
                    CustomizeVisibilityFilter.ALL.name to stringResource(R.string.settings_customize_filter_all),
                    CustomizeVisibilityFilter.VISIBLE.name to stringResource(R.string.settings_customize_filter_visible),
                    CustomizeVisibilityFilter.HIDDEN.name to stringResource(R.string.settings_customize_filter_hidden),
                ),
                selected = visibilityFilter.name,
                onSelect = { value ->
                    CustomizeVisibilityFilter.entries.firstOrNull { it.name == value }
                        ?.let(vm::setVisibilityFilter)
                    scope.launch { listState.scrollToItem(0) }
                    showFilterPicker = false
                },
                onDismiss = { showFilterPicker = false },
            )
        }

        if (restoringDefaults) {
            PinConfirmDialog(
                title = stringResource(
                    R.string.settings_customize_restore_defaults_title,
                    stringResource(
                        when (section) {
                            MediaType.LIVE -> R.string.settings_live_tv
                            MediaType.MOVIE -> R.string.settings_movies
                            else -> R.string.settings_series
                        },
                    ),
                    restorePlaylist ?: stringResource(R.string.content_all_playlists),
                ),
                message = stringResource(R.string.settings_customize_restore_defaults_description),
                confirmLabel = stringResource(R.string.common_reset),
                onConfirm = { vm.restoreSectionDefaults(); restoringDefaults = false },
                onDismiss = { restoringDefaults = false },
            )
        }

        deletingCategory?.let { row ->
            PinConfirmDialog(
                title = stringResource(R.string.settings_customize_delete_category, row.displayName),
                message = stringResource(R.string.settings_customize_delete_category_description),
                confirmLabel = stringResource(R.string.common_delete),
                onConfirm = {
                    vm.deleteCustomCategory(row)
                    deletingCategory = null
                    renaming = null
                },
                onDismiss = { deletingCategory = null },
            )
        }

        renaming?.let { row ->
            val isCustom = row.categoryId == null
            TextInputDialog(
                title = stringResource(if (isCustom) R.string.settings_customize_rename_or_delete_category else R.string.settings_customize_rename_category),
                initial = row.displayName,
                hint = stringResource(R.string.settings_customize_rename_hint, row.originalName),
                onConfirm = { vm.renameCategory(row, it.takeIf { t -> t.isNotBlank() }); renaming = null },
                onDismiss = { renaming = null },
                onDelete = if (isCustom) { { deletingCategory = row; renaming = null } } else null,
            )
        }

        if (creatingCategory) {
            TextInputDialog(
                title = stringResource(R.string.settings_customize_new_category_title),
                hint = stringResource(R.string.settings_customize_new_category_description),
                confirmLabel = stringResource(R.string.common_create),
                allowBlank = false,
                onConfirm = { vm.createCustomCategory(it); creatingCategory = false },
                onDismiss = { creatingCategory = false },
            )
        }

        rangeEnd?.let { row ->
            val count = vm.keysInRange(row)?.size ?: 0
            RangeHideDialog(
                count = count,
                onHide = { vm.applyRange(row, hidden = true); rangeEnd = null },
                onShow = { vm.applyRange(row, hidden = false); rangeEnd = null },
                onDismiss = { vm.cancelRange(); rangeEnd = null },
            )
        }

        BulkRenameFlow(vm.bulk, returnFocus = dialogReturn)

        checkingPin?.let { next ->
            val current = pinLock.pin
            if (current == null) {
                checkingPin = null
            } else {
                tv.own.owntv.features.profiles.PinPrompt(
                    pin = current,
                    door = tv.own.owntv.core.categorylock.PinDoor.CATEGORY,
                    onUnlock = {
                        checkingPin = null
                        firstPin = ""; confirmPinStage = false; pinMismatch = false
                        editingPin = next
                    },
                    onDismiss = { checkingPin = null },
                )
            }
        }

        editingPin?.let { mode ->
            when (mode) {
                PinEdit.REMOVE -> PinConfirmDialog(
                    title = stringResource(R.string.settings_customize_remove_pin_title),
                    message = stringResource(R.string.settings_customize_remove_pin_locks),
                    confirmLabel = stringResource(R.string.settings_customize_remove),
                    onConfirm = { vm.setPin(null); editingPin = null },
                    onDismiss = { editingPin = null },
                )
                PinEdit.SET, PinEdit.CHANGE -> {
                    if (confirmPinStage) {
                        key("confirm", pinMismatch) {
                            PinDialog(
                                title = stringResource(if (pinMismatch) R.string.settings_customize_pin_mismatch else R.string.settings_customize_confirm_pin),
                                onSubmit = { entered ->
                                    if (entered == firstPin) {
                                        vm.setPin(entered); editingPin = null
                                    } else {
                                        pinMismatch = true
                                    }
                                },
                                onDismiss = { editingPin = null },
                                compact = true,
                            )
                        }
                    } else {
                        key("first") {
                            PinDialog(
                                title = stringResource(R.string.settings_customize_new_pin),
                                onSubmit = { entered ->
                                    firstPin = entered
                                    confirmPinStage = true
                                    pinMismatch = false
                                },
                                onDismiss = { editingPin = null },
                                compact = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneCategoryDialog(
    rows: List<CustomizeCatRow>,
    onToggleHidden: suspend (key: String, hidden: Boolean) -> Unit,
    onRename: suspend (key: String, newName: String?) -> Unit,
    onSetAllHidden: suspend (hidden: Boolean) -> Unit,
    onMove: suspend (key: String, kind: MoveKind) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestRows = remember { mutableStateOf(rows) }
    LaunchedEffect(rows) { latestRows.value = rows }
    val saveLabel = stringResource(R.string.customize_phone_server_save)
    val authTitle = stringResource(R.string.customize_phone_server_auth_title)
    val authDescription = stringResource(R.string.customize_phone_server_auth_description)
    val continueLabel = stringResource(R.string.customize_phone_server_continue)
    val invalidPinLabel = stringResource(R.string.customize_phone_server_invalid_pin)
    val lockedLabel = stringResource(R.string.customize_phone_server_locked)
    val editorTitle = stringResource(R.string.customize_phone_server_editor_title)
    val editorDescription = stringResource(R.string.customize_phone_server_editor_description)
    val updateFailedLabel = stringResource(R.string.customize_phone_server_update_failed)
    val savedLabel = stringResource(R.string.customize_phone_server_saved)
    val showLabel = stringResource(R.string.customize_phone_server_show)
    val hideLabel = stringResource(R.string.customize_phone_server_hide)
    val showAllLabel = stringResource(R.string.customize_phone_server_show_all)
    val hideAllLabel = stringResource(R.string.customize_phone_server_hide_all)
    val moveFirstLabel = stringResource(R.string.customize_phone_server_move_first)
    val moveUpLabel = stringResource(R.string.customize_phone_server_move_up)
    val moveDownLabel = stringResource(R.string.customize_phone_server_move_down)
    val moveLastLabel = stringResource(R.string.customize_phone_server_move_last)
    val moveFirstShortLabel = stringResource(R.string.customize_phone_server_move_first_short)
    val moveUpShortLabel = stringResource(R.string.customize_phone_server_move_up_short)
    val moveDownShortLabel = stringResource(R.string.customize_phone_server_move_down_short)
    val moveLastShortLabel = stringResource(R.string.customize_phone_server_move_last_short)
    val phoneDescription = stringResource(R.string.customize_phone_server_tv_description)

    val server = remember(
        scope, saveLabel, showLabel, hideLabel, showAllLabel, hideAllLabel, moveFirstLabel,
        moveUpLabel, moveDownLabel, moveLastLabel, moveFirstShortLabel, moveUpShortLabel,
        moveDownShortLabel, moveLastShortLabel, authTitle, authDescription, continueLabel,
        invalidPinLabel, lockedLabel, editorTitle, editorDescription, updateFailedLabel, savedLabel,
    ) {
        PhoneCategoryServer(
            scope = scope,
            saveLabel = saveLabel,
            showLabel = showLabel,
            hideLabel = hideLabel,
            showAllLabel = showAllLabel,
            hideAllLabel = hideAllLabel,
            moveFirstLabel = moveFirstLabel,
            moveUpLabel = moveUpLabel,
            moveDownLabel = moveDownLabel,
            moveLastLabel = moveLastLabel,
            moveFirstShortLabel = moveFirstShortLabel,
            moveUpShortLabel = moveUpShortLabel,
            moveDownShortLabel = moveDownShortLabel,
            moveLastShortLabel = moveLastShortLabel,
            authTitle = authTitle,
            authDescription = authDescription,
            continueLabel = continueLabel,
            invalidPinLabel = invalidPinLabel,
            lockedLabel = lockedLabel,
            editorTitle = editorTitle,
            editorDescription = editorDescription,
            updateFailedLabel = updateFailedLabel,
            savedLabel = savedLabel,
            getCategories = {
                latestRows.value.map { r ->
                    PhoneCategoryDto(
                        key = r.key,
                        title = r.displayName,
                        hidden = r.hidden,
                        originalTitle = r.originalName,
                    )
                }
            },
            onToggleHidden = onToggleHidden,
            onRename = onRename,
            onSetAllHidden = onSetAllHidden,
            onMove = onMove,
        )
    }

    LaunchedEffect(Unit) { server.start() }
    DisposableEffect(Unit) { onDispose { server.stop() } }
    BackHandler { server.stop(); onDismiss() }

    val urls = remember(server) { server.localUrls() }
    val targetUrl = urls.firstOrNull().orEmpty()
    val qrBitmap = remember(targetUrl) {
        if (targetUrl.isBlank()) null else buildQrBitmap(targetUrl)
    }

    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = { server.stop(); onDismiss() },
        title = stringResource(R.string.setup_from_phone),
        body = phoneDescription,
        width = 820.mpx,
        buttons = {
            tv.own.owntv.ui.stage.StagePopupButton(
                stringResource(R.string.common_back),
                onClick = { server.stop(); onDismiss() },
            )
        },
    ) {
        if (qrBitmap != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.mpx),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.mpx),
            ) {
                Box(
                    Modifier
                        .size(200.mpx)
                        .clip(RoundedCornerShape(18.mpx))
                        .background(Color.White)
                        .padding(12.mpx),
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.common_qr_code_companion_url),
                        contentScale = ContentScale.Fit,
                    )
                }
                Column {
                    Text(
                        stringResource(R.string.settings_remote_or_open),
                        style = tv.own.owntv.ui.theme.stageText(17, 500),
                        color = tv.own.owntv.ui.theme.StageColors.Body,
                    )
                    urls.forEach { url ->
                        Text(
                            url,
                            style = tv.own.owntv.ui.theme.stageText(21, 800),
                            color = tv.own.owntv.ui.theme.StageColors.Text,
                            modifier = Modifier.padding(top = 4.mpx),
                        )
                    }
                    Row(
                        Modifier.padding(top = 6.mpx),
                        horizontalArrangement = Arrangement.spacedBy(8.mpx),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.local_sync_pin_label),
                            style = tv.own.owntv.ui.theme.stageText(17, 500),
                            color = tv.own.owntv.ui.theme.StageColors.Body,
                        )
                        Text(
                            server.pin,
                            style = tv.own.owntv.ui.theme.stageText(30, 800, 0.4f.em),
                            color = tv.own.owntv.ui.theme.stageAccent.accent,
                        )
                    }
                }
            }
        }
    }
}

private fun buildQrBitmap(text: String, size: Int = 360): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) {
        for (y in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    bmp
}.getOrNull()

@Composable
private fun RangeHideDialog(count: Int, onHide: () -> Unit, onShow: () -> Unit, onDismiss: () -> Unit) {
    val hideFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { hideFocus.requestFocus() } }
    BackHandler { onDismiss() }
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_customize_hide_show_title),
        body = pluralStringResource(R.plurals.settings_customize_selected_categories, count, count),
        width = 864.mpx,
        buttons = {
            tv.own.owntv.ui.stage.StagePopupButton(stringResource(R.string.common_cancel), onClick = onDismiss, primary = false)
            tv.own.owntv.ui.stage.StagePopupButton(stringResource(R.string.settings_customize_show), onClick = onShow, primary = false)
            tv.own.owntv.ui.stage.StagePopupButton(stringResource(R.string.settings_customize_hide), onClick = onHide, modifier = Modifier.focusRequester(hideFocus))
        },
    )
}

@Composable
private fun CategoryRow(
    row: CustomizeCatRow,
    inRangeMode: Boolean,
    inRenameRange: Boolean,
    isInSpan: Boolean,
    focusRequester: FocusRequester,
    upFocusRequester: FocusRequester?,
    actionsFocus: FocusRequester,
    keepPanel: Boolean,
    onRowFocused: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveTop: () -> Unit,
    onMoveBottom: () -> Unit,
    onMoveLongPress: () -> Unit,
    onRename: () -> Unit,
    onRenameLongPress: () -> Unit,
    onPickRenameEnd: () -> Unit,
    onToggleHidden: () -> Unit,
    onHideLongPress: () -> Unit,
    onPickRangeEnd: () -> Unit,
    onOpenItems: () -> Unit,
) {
    val meta = listOfNotNull(
        row.hidden.takeIf { it }?.let { stringResource(R.string.settings_customize_hidden) },
        row.renamed.takeIf { it }?.let { stringResource(R.string.settings_customize_was, row.originalName) },
        row.providerName,
    ).joinToString(stringResource(R.string.settings_customize_metadata_separator))
    val actions = listOf(
        StageAction(OwnTVIcon.PAGE_TOWARD_FIRST, stringResource(R.string.settings_customize_move_top), onMoveTop, onMoveLongPress),
        StageAction(OwnTVIcon.CHEVRON_UP, stringResource(R.string.settings_row_menu_move_up), onMoveUp, onMoveLongPress),
        StageAction(OwnTVIcon.CHEVRON_DOWN, stringResource(R.string.settings_row_menu_move_down), onMoveDown, onMoveLongPress),
        StageAction(OwnTVIcon.PAGE_TOWARD_LAST, stringResource(R.string.settings_customize_move_bottom), onMoveBottom, onMoveLongPress),
        StageAction(OwnTVIcon.PENCIL, stringResource(R.string.settings_customize_rename), { if (inRenameRange) onPickRenameEnd() else onRename() }, onRenameLongPress),
        StageAction(
            OwnTVIcon.EYE_OFF,
            stringResource(if (row.hidden) R.string.settings_customize_show else R.string.settings_customize_hide),
            { if (inRangeMode) onPickRangeEnd() else onToggleHidden() },
            onHideLongPress,
        ),
    )
    StageSettingRow(
        icon = OwnTVIcon.FOLDER,
        title = row.displayName,
        desc = meta.ifBlank { null },
        value = if (row.hidden) SettingValue.Custom {
            Text(stringResource(R.string.settings_customize_hidden), style = tv.own.owntv.ui.theme.stageText(18, 700), color = tv.own.owntv.ui.theme.StageColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else SettingValue.Opens(null),
        onClick = onOpenItems,
        marked = isInSpan,
        keepPanel = keepPanel,
        help = SettingHelp(
            title = row.displayName,
            text = stringResource(R.string.settings_customize_description),
            hints = listOf(
                stringResource(R.string.common_ok) to stringResource(R.string.settings_key_open),
                "▶" to stringResource(R.string.settings_key_actions),
                stringResource(R.string.common_back) to stringResource(R.string.common_nav_settings),
            ),
            extra = { StageActionColumn(actions, focusRequester, actionsFocus) },
            footer = { SpanHelpBlock() },
        ),
        modifier = Modifier
            .focusRequester(focusRequester)
            .then(if (upFocusRequester != null) Modifier.upTo(upFocusRequester) else Modifier)
            .focusProperties { right = actionsFocus }
            .onFocusChanged { if (it.isFocused) onRowFocused() },
    )
}

private enum class PinEdit { SET, CHANGE, REMOVE }

@Composable
private fun PinConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val confirmFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { confirmFocus.requestFocus() } }
    BackHandler { onDismiss() }
    tv.own.owntv.ui.stage.StagePopup(
        onDismiss = onDismiss,
        title = title,
        body = message,
        width = 522.mpx,
        buttons = {
            tv.own.owntv.ui.stage.StagePopupButton(stringResource(R.string.common_cancel), onClick = onDismiss, primary = false)
            tv.own.owntv.ui.stage.StagePopupButton(confirmLabel, onClick = onConfirm, modifier = Modifier.focusRequester(confirmFocus))
        },
    )
}

internal fun Modifier.upTo(target: FocusRequester): Modifier = onPreviewKeyEvent { e ->
    if (e.key != androidx.compose.ui.input.key.Key.DirectionUp) return@onPreviewKeyEvent false
    if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) runCatching { target.requestFocus() }
    true
}
