package com.z_company.route.component.servicephase

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.z_company.route.component.HeaderTile

@Composable
internal fun Du61VoiceTile(onClick: () -> Unit, enabled: Boolean = true) {
    HeaderTile(onClick = onClick, description = "Настройка голоса ДУ-61", enabled = enabled) {
        PstIcon(PstIcons.Speaker, 20.dp, Pst.text, description = "Настройка голоса ДУ-61")
    }
}

/** Общая нижняя часть редактора и списка предупреждений ДУ‑61. */
@Composable
internal fun Du61BottomActions(
    message: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Pst.bg), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalDivider(color = Pst.border)
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            message?.invoke()
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
internal fun Du61BottomAction(
    label: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    isAdd: Boolean = false,
) {
    if (isAdd) {
        PstButton(label, onClick, modifier, kind = PstButtonKind.CTA, icon = PstIcons.Plus,
            enabled = enabled, height = 52.dp, contentPadding = PaddingValues(horizontal = 16.dp))
    } else {
        Box(
            modifier.size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (enabled) Pst.accentSoft else Pst.bgSubtle)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(22.dp),
                tint = if (enabled) Pst.accent else Pst.textFaint)
        }
    }
}
