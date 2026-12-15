package com.z_company.route.component.servicephase

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.z_company.core.ui.component.LoadingSphere

/**
 * Блок «идёт определение» в слоте блока плеча на карте (15.12.2026): сфера и заголовок постоянные, подпись под ней
 * меняется по шагу [step] — как в шторке авторезаполнения редактора («Ищем крайние станции…» и далее). Шаг задаёт
 * владелец: конвейер плеча берёт его из [com.z_company.route.viewmodel.AutoFillState.Loading], загрузка участка
 * гоняет свой таймер. Подпись меньше списка шагов показывает последнюю.
 */
@Composable
internal fun MapDeterminationLoading(
    title: String,
    captions: List<String>,
    step: Int,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Карта остаётся видимой и рабочей, пока определение идёт.
        LoadingSphere(diameter = 64.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
            Crossfade(targetState = captions[step.coerceIn(0, captions.lastIndex)], label = "determination-caption") { c ->
                Text(c, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted, maxLines = 2)
            }
        }
        if (onCancel != null) {
            PstButton("Отмена", onCancel, kind = PstButtonKind.TEXT, height = 36.dp, fontSize = 13)
        }
    }
}

/** Подписи шагов конвейера плеча (как в шторке авторезаполнения редактора, PhaseAutoFillSheet). */
internal val LegDeterminationCaptions = listOf(
    "Ищем крайние станции…",
    "Ищем путь между станциями…",
    "Собираем станции и О.П. на пути…",
)

/** Подписи загрузки справочного участка: ось и станции в нём есть, поэтому шаги — про сборку показа. */
internal val SectionLoadingCaptions = listOf(
    "Загружаем участок…",
    "Прокладываем маршрут по оси…",
    "Определяем станции и расстояния…",
)
