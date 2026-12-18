package com.z_company.route.ui.settings

import com.z_company.core.ui.snackbar.showAppNotice
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.z_company.core.ui.theme.MonoFont
import com.z_company.core.ui.theme.Shapes
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.route.component.ScrollHidingBottomBar
import com.z_company.route.component.OutlinedTextFieldApp
import com.z_company.route.component.StationDropdownMenu
import com.z_company.route.component.rememberBottomBarScrollState
import com.z_company.route.viewmodel.SeriesListViewModel
import kotlinx.coroutines.launch

@Composable
fun SettingsSeriesListContent(
    viewModel: SeriesListViewModel,
    legacyNames: List<String>,
    onOpenEditor: (String?) -> Unit,
    onOpenLegacy: (String) -> Unit,
) {
    val series by viewModel.seriesFlow.collectAsState()
    val permanentLocos by viewModel.permanentLocos.collectAsState()

    // Блок «Постоянный локомотив»: список с выбранным + шторка добавления
    // (серия с выпадающим списком, номер необязателен).
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showPermanentSheet by remember { mutableStateOf(false) }

    // Серия «с нормой» = задана приёмка и/или сдача. Только такие идут в группы
    // по типу тяги. Записи без норм считаем такими же «старыми», как имена из
    // locomotiveSeriesList — они собираются в нижнем разделе «без норм».
    fun LocomotiveSeries.hasNorm() =
        acceptanceDurationMin != null || deliveryDurationMin != null ||
            acceptanceHandToHandMin != null || deliveryHandToHandMin != null

    val withNorms = series.filter { it.hasNorm() }
    val electric = withNorms.filter { it.type == LocoType.ELECTRIC }
    val diesel = withNorms.filter { it.type == LocoType.DIESEL }

    val recordNames = series.map { it.name.trim().lowercase() }.toSet()
    // Нижний раздел: записи без норм (открываются по id) + «старые» имена из
    // locomotiveSeriesList, которым не сопоставлена запись (открываются по имени).
    val noNormItems: List<NoNormItem> =
        series.filter { !it.hasNorm() }.map { NoNormItem(it.name, it.seriesId) } +
            legacyNames
                .map { it.trim() }
                .filter { it.isNotBlank() && it.lowercase() !in recordNames }
                .distinct()
                .map { NoNormItem(it, null) }

    // Кнопка «Добавить серию» уезжает вниз при прокрутке вверх и возвращается при прокрутке назад.
    val addBarScroll = rememberBottomBarScrollState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(addBarScroll.nestedScroll)
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // ── Постоянный локомотив ────────────────────────────────────────────
        Text(
            text = "ПОСТОЯННЫЙ ЛОКОМОТИВ",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
            modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)
        )
        PermanentLocosCard(
            items = permanentLocos,
            onSelect = { item ->
                viewModel.selectPermanent(item)
                scope.launch { snackbarHostState.showAppNotice("${item.label()} будет подставляться в новые маршруты") }
            },
            onRemove = { item ->
                viewModel.removePermanent(item)
                scope.launch {
                    snackbarHostState.showAppNotice(
                        if (item.selected) "Постоянный локомотив убран"
                        else "${item.label()} убран из списка"
                    )
                }
            },
            onAdd = { showPermanentSheet = true },
        )

        if (showPermanentSheet) {
            PermanentLocoSheet(
                seriesNames = series.map { it.name.trim() }.filter { it.isNotBlank() } +
                    legacyNames.map { it.trim() }.filter { it.isNotBlank() },
                onSave = { seriesName, number ->
                    viewModel.addPermanent(seriesName, number)
                    showPermanentSheet = false
                    scope.launch {
                        snackbarHostState.showAppNotice(
                            "$seriesName${number.trim().ifEmpty { "" }.let { if (it.isEmpty()) "" else " · №$it" }} будет подставляться в новые маршруты"
                        )
                    }
                },
                onClose = { showPermanentSheet = false },
            )
        }
        // ── Конец блока «Постоянный локомотив» ──────────────────────────────

        if (withNorms.isEmpty() && noNormItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Нет сохранённых серий",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Добавьте серии с нормами приёмки и сдачи",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (electric.isNotEmpty()) {
            Text(
                text = "ЭЛЕКТРОВОЗЫ · ${electric.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)
            )
            SeriesGroupCard(items = electric, onOpenEditor = onOpenEditor)
        }

        if (diesel.isNotEmpty()) {
            Text(
                text = "ТЕПЛОВОЗЫ · ${diesel.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)
            )
            SeriesGroupCard(items = diesel, onOpenEditor = onOpenEditor)
        }

        // Серии без норм приёмки/сдачи — ниже, с пометкой
        if (noNormItems.isNotEmpty()) {
            Text(
                text = "БЕЗ НОРМ ПРИЁМКИ И СДАЧИ · ${noNormItems.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp)
            )
            LegacySeriesCard(
                items = noNormItems,
                onClickItem = { item ->
                    if (item.id != null) onOpenEditor(item.id)
                    else onOpenLegacy(item.name)
                }
            )
            Text(
                text = "Откройте серию и задайте нормы — они будут подставляться " +
                    "автоматически в шторке локомотива.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        }

        // Место под плавающую кнопку.
        Spacer(Modifier.height(80.dp))
    }

    ScrollHidingBottomBar(
        visible = addBarScroll.visible,
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 16.dp)
                .shadow(elevation = 2.dp, shape = Shapes.medium)
                .background(color = MaterialTheme.colorScheme.tertiary, shape = Shapes.medium)
                .clickable { onOpenEditor(null) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(com.z_company.core.R.drawable.ic_add),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "  Добавить серию",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onPrimary
            )
        }
    }

    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 84.dp)
    )
    }
}

private fun PermanentLoco.label(): String =
    if (number.isNullOrBlank()) series else "$series · №$number"

/** Карточка «Постоянный локомотив» вверху справочника серий: список
 *  постоянных, тап по строке выбирает её, × убирает из списка. */
@Composable
private fun PermanentLocosCard(
    items: List<PermanentLoco>,
    onSelect: (PermanentLoco) -> Unit,
    onRemove: (PermanentLoco) -> Unit,
    onAdd: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 2.dp, shape = Shapes.medium)
            .background(color = MaterialTheme.colorScheme.secondary, shape = Shapes.medium)
    ) {
        if (items.isEmpty()) {
            // Пустое значение: тап открывает шторку добавления.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onAdd)
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(com.z_company.core.R.drawable.ic_star_border),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.size(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Не выбран",
                        style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFont),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                    )
                    Text(
                        text = "Нажмите, чтобы добавить постоянный локомотив",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    )
                }
                Icon(
                    painter = painterResource(com.z_company.core.R.drawable.keyboard_arrow_right_24px),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            items.forEachIndexed { idx, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(item) }
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(
                            if (item.selected) com.z_company.core.R.drawable.ic_star
                            else com.z_company.core.R.drawable.ic_star_border
                        ),
                        contentDescription = if (item.selected) "Выбран" else null,
                        tint = if (item.selected) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.size(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.label(),
                            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFont),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (item.selected) "Подставляется в новые маршруты"
                            else "Нажмите, чтобы выбрать",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        )
                    }
                    IconButton(onClick = { onRemove(item) }) {
                        Icon(
                            painter = painterResource(com.z_company.core.R.drawable.ic_clear),
                            contentDescription = "Убрать из списка",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (idx < items.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                }
            }
        }
        // Строка добавления — как «Добавить серию» внизу списка серий.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onAdd)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(com.z_company.core.R.drawable.ic_add),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "  Добавить локомотив",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

/** Шторка добавления постоянного локомотива: серия с выпадающим списком
 *  и номер (необязателен). Сохранить можно только с непустой серией. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PermanentLocoSheet(
    seriesNames: List<String>,
    onSave: (series: String, number: String) -> Unit,
    onClose: () -> Unit,
) {
    var seriesText by remember { mutableStateOf("") }
    var numberText by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    val suggestions = remember(seriesText) {
        if (seriesText.isBlank()) seriesNames.distinctBy { it.lowercase() }
        else seriesNames.filter { it.startsWith(seriesText.trim(), ignoreCase = true) }
            .distinctBy { it.lowercase() }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { Spacer(Modifier.height(6.dp)) },
    ) {
        // Поля — в общем стиле приложения: скругление 14.dp, фон secondary,
        // рамка outlineVariant (как в форме локомотива и поезда).
        val fieldShape = RoundedCornerShape(14.dp)
        val fieldTextStyle = MaterialTheme.typography.bodyLarge.copy(
            fontFamily = com.z_company.core.ui.theme.MonoFont
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Постоянный локомотив",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            ExposedDropdownMenuBox(
                expanded = menuExpanded,
                onExpandedChange = { menuExpanded = it }
            ) {
                OutlinedTextFieldApp(
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, true),
                    value = seriesText,
                    onValueChange = {
                        seriesText = it
                        menuExpanded = suggestions.isNotEmpty()
                    },
                    placeholder = {
                        Text(
                            text = "Серия",
                            style = LocalTextStyle.current.copy(fontWeight = FontWeight.Light),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    textStyle = fieldTextStyle,
                    singleLine = true,
                    fieldElevation = 0.dp,
                    shape = fieldShape,
                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                    colorBackgroundEmptyField = MaterialTheme.colorScheme.secondary,
                    colorBackgroundNotEmptyField = MaterialTheme.colorScheme.secondary,
                )
                StationDropdownMenu(
                    expanded = menuExpanded,
                    currentText = seriesText,
                    stations = suggestions,
                    onSelect = { selection ->
                        seriesText = selection
                        menuExpanded = false
                    },
                    onDelete = {},
                    onDismiss = { menuExpanded = false },
                )
            }
            OutlinedTextFieldApp(
                modifier = Modifier.fillMaxWidth(),
                value = numberText,
                onValueChange = { numberText = it },
                placeholder = {
                    Text(
                        text = "Номер (необязательно)",
                        style = LocalTextStyle.current.copy(fontWeight = FontWeight.Light),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                textStyle = fieldTextStyle,
                singleLine = true,
                fieldElevation = 0.dp,
                shape = fieldShape,
                borderColor = MaterialTheme.colorScheme.outlineVariant,
                colorBackgroundEmptyField = MaterialTheme.colorScheme.secondary,
                colorBackgroundNotEmptyField = MaterialTheme.colorScheme.secondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onClose) {
                    Text("Отмена", color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.size(8.dp))
                TextButton(
                    onClick = { onSave(seriesText, numberText) },
                    enabled = seriesText.isNotBlank()
                ) {
                    Text("Сохранить", color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

/** Строка без норм: существующая запись (id != null) или «старое» имя (id == null). */
data class NoNormItem(val name: String, val id: String?)

@Composable
private fun LegacySeriesCard(
    items: List<NoNormItem>,
    onClickItem: (NoNormItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 2.dp, shape = Shapes.medium)
            .background(color = MaterialTheme.colorScheme.secondary, shape = Shapes.medium)
    ) {
        items.forEachIndexed { idx, item ->
            LegacySeriesRow(name = item.name, onClick = { onClickItem(item) })
            if (idx < items.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}

@Composable
private fun LegacySeriesRow(
    name: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFont),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "Норма приёмки и сдачи не задана",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            )
        }
        Icon(
            painter = painterResource(com.z_company.core.R.drawable.keyboard_arrow_right_24px),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun SeriesGroupCard(
    items: List<LocomotiveSeries>,
    onOpenEditor: (String?) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 2.dp, shape = Shapes.medium)
            .background(color = MaterialTheme.colorScheme.secondary, shape = Shapes.medium)
    ) {
        items.forEachIndexed { idx, s ->
            com.z_company.route.ui.SeriesRow(
                series = s,
                onClick = { onOpenEditor(s.seriesId) },
                showChevron = true
            )
            if (idx < items.lastIndex) {
                HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}
