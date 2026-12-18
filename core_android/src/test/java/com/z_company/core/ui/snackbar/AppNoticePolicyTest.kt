package com.z_company.core.ui.snackbar

import androidx.compose.material3.SnackbarDuration
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppNoticePolicyTest {
    @Test fun shortRouteAndSpLotkaConfirmationsUseNativeToast() {
        for (msg in listOf("Маршрут сохранен", "Маршрут сохранён", "Маршрут сохранен в облаке",
            "Локомотивы связаны в сплотку", "Сплотка разъединена")) {
            assertTrue(useNativeNotice(msg, null, false, SnackbarDuration.Short))
        }
    }

    @Test fun actionsAndLongMessagesStayActionableAndReadable() {
        assertFalse(useNativeNotice("Маршрут удалён", "Отменить", false, SnackbarDuration.Short))
        assertFalse(useNativeNotice("Синхронизация", null, true, SnackbarDuration.Short))
        assertFalse(useNativeNotice("Ожидание", null, false, SnackbarDuration.Indefinite))
        assertFalse(useNativeNotice("Ошибка", null, false, SnackbarDuration.Long))
        assertFalse(useNativeNotice("Сначала первая строка\nЗатем вторая", null, false, SnackbarDuration.Short))
        assertFalse(useNativeNotice("аб".repeat(34), null, false, SnackbarDuration.Short))
    }
}
