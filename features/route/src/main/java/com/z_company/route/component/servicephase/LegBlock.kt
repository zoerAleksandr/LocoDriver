package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.z_company.domain.track.OfflineLeg
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.use_cases.StationDirectoryUseCase
import org.koin.compose.koinInject
import com.z_company.route.viewmodel.AutoFillFailure
import com.z_company.route.viewmodel.AutoFillState
import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel
import com.z_company.route.viewmodel.message

/**
 * Плечо поезда для экранов ДУ-61 (ограничения поезда, добавление, профиль пути, карта): одно и то же везде. [phase] - полное плечо из справочника
 * (со станциями); [onUpdate] сохраняет его тем же путём, что редактор плеча; [onOpenEditor] открывает справочник (когда автоопределение не смогло).
 */
internal class LegContext(
    val title: String?,
    val phase: ServicePhase?,
    val country: String,
    /** Концы плеча по названиям (отправление, прибытие) - есть даже у плеча без геоданных; null - плеча нет. */
    val endNames: Pair<String, String>? = null,
    val onSelect: () -> Unit,
    val onUpdate: (ServicePhase) -> Unit,
    val onAddNames: (List<String>) -> Unit,
    val onOpenEditor: () -> Unit,
    /** Справочник плеч можно открыть с этого экрана (на карте с Главного его нет). */
    val editorAvailable: Boolean = true,
    /** Открыть редактор плеча как есть, без автоопределения («Уточнить» на карте, когда путь не найден); null - недоступно. */
    val onEditLeg: (() -> Unit)? = null,
    /** Редактор плеча открывается поверх карты (карта остаётся); false - карта закрывается перед открытием редактора. */
    val editOverMap: Boolean = false,
    /**
     * Плечи для выбора прямо на карте поезда (SCREEN_SPECS §6.9, «Выбор плеча на карте»): список, выбор и редактор,
     * который карта открывает поверх себя. null - выбора на карте нет (просмотр трека, старые входы).
     */
    val picker: LegPicker? = null,
)

/** Для выбора места ДУ-61 нужны станции, не повторная проверка измеренного расстояния плеча. */
internal fun shouldOfferLegDetermination(phase: ServicePhase?, allowDetermination: Boolean = true): Boolean =
    allowDetermination && phase?.isStationsDetermined == false

/** Строка плеча, отметка проверки или предложение определить ещё неизвестные станции. */
@Composable
internal fun LegBlock(ctx: LegContext, modifier: Modifier = Modifier, allowDetermination: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LegRow(title = ctx.title, onSelectLeg = ctx.onSelect)
        val phase = ctx.phase
        if (ctx.title != null && phase != null &&
            (phase.isMapVerified || shouldOfferLegDetermination(phase, allowDetermination))
        ) LegDetermineRow(ctx, phase)
    }
}

@Composable
internal fun LegDetermineRow(ctx: LegContext, phase: ServicePhase, wideButtonText: String? = null) {
    if (phase.isMapVerified) {
        Row(
            Modifier.background(Pst.success.copy(alpha = 0.12f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PstIcon(PstIcons.Check, 14.dp, Pst.success)
            Text("Плечо проверено и найдено на карте", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = Pst.text)
        }
        return
    }
    val vm: ServicePhaseAutoFillViewModel = viewModel(key = "leg-determine")
    val state by vm.state.collectAsState()
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var refine by remember { mutableStateOf<String?>(null) }
    // Сохранение плеча идёт в фоне, список плеч обновляется чуть позже: до этого показываем ход работы, а не «не определено».
    var applying by remember { mutableStateOf(false) }
    LaunchedEffect(applying, phase) {
        if (applying) {
            kotlinx.coroutines.delay(5_000)
            applying = false
        }
    }
    val directory: StationDirectoryUseCase = koinInject()
    val repo: SectionProfileRepository = koinInject()
    var offlineNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state, running) {
        if (!running) return@LaunchedEffect
        when (val st = state) {
            is AutoFillState.Ready -> {
                ctx.onAddNames(LegDetermination.stationNames(st))
                // Координаты станций берутся из справочника (единый источник): подпись «измерено по карте» считается по плечу уже в таком
                // виде, иначе при следующем показе справочник подменит координаты и пометка пропадёт.
                ctx.onUpdate(LegDetermination.withSignature(directory.resolve(LegDetermination.fromAutoFill(phase, st))))
                vm.cancel()
                applying = true
                running = false
            }
            // Нужны уточнения: пользователю объясняем, каких именно, и переходим в справочник только с его согласия.
            is AutoFillState.ChooseRoute -> { vm.cancel(); running = false; refine = "Между станциями плеча несколько путей: нужно выбрать нужный маршрут." }
            is AutoFillState.Choose -> { vm.cancel(); running = false; refine = "Название станции «${st.query}» подходит нескольким станциям на карте: нужно выбрать нужную." }
            is AutoFillState.Failed -> {
                vm.cancel()
                running = false
                when (st.failure) {
                    AutoFillFailure.STATION_NOT_FOUND ->
                        refine = "Станция ${st.name?.let { "«$it» " }.orEmpty()}не найдена на карте: у неё нет координат, их нужно указать."
                    AutoFillFailure.NO_PATH ->
                        refine = "Между станциями плеча не удалось проложить путь по рельсам: станция может стоять не на той ветке, а маршрут быть слишком сложным."
                    // Сеть, лимит, занятость сервера: считаем плечо по скачанным участкам (без интернета); нет - просто повторить позже.
                    else -> {
                        val offline = OfflineLeg.determine(repo.cachedSections(), phase.departureStation, phase.arrivalStation)
                        if (offline != null) {
                            ctx.onAddNames(offline.stations.map { it.name })
                            ctx.onUpdate(LegDetermination.withSignature(directory.resolve(LegDetermination.fromOffline(phase, offline))))
                            applying = true
                            offlineNote = "Нет связи с сервером: плечо определено по скачанному участку «${offline.sectionName}»."
                        } else {
                            message = st.failure.message() + ". Скачайте нужные участки заранее: Профиль → Скачанные участки."
                        }
                    }
                }
            }
            else -> Unit
        }
    }
    refine?.let { reason ->
        com.z_company.route.component.AppAlertDialog(
            onDismissRequest = { refine = null },
            title = "Плечо требует уточнений",
            text = if (ctx.editorAvailable) "$reason\n\nОткройте редактор плеча, чтобы уточнить." else "$reason\n\nУточните плечо в редакторе плеча.",
            confirmText = if (ctx.editorAvailable) "В редактор" else "Понятно",
            dismissText = if (ctx.editorAvailable) "Не сейчас" else null,
            onConfirm = { refine = null; if (ctx.editorAvailable) ctx.onOpenEditor() },
        )
    }
    val start = {
        message = null
        running = true
        LegDetermination.start(vm, phase, ctx.country)
    }
    // Широкая кнопка без пояснительного блока (шторка карты «У плеча нет геоданных»: пояснение уже в её заголовке).
    if (wideButtonText != null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (running || applying) {
                Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Pst.accent)
                }
            } else {
                PstButton(wideButtonText, { start() }, kind = PstButtonKind.FILLED, height = 48.dp, fontSize = 15, modifier = Modifier.fillMaxWidth())
            }
            message?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.danger) }
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Плечо не проверено на карте: расстояние, координаты и промежуточные станции не определены.",
                style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted, modifier = Modifier.weight(1f),
            )
            if (running || applying) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Pst.accent)
            } else {
                PstButton(
                    "Определить",
                    { start() },
                    kind = PstButtonKind.FILLED, height = 40.dp, fontSize = 14,
                )
            }
        }
        message?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.danger) }
        offlineNote?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted) }
    }
}
