package com.z_company.route.util

import android.content.Context
import android.content.Intent
import com.z_company.domain.entities.route.Route
import com.z_company.repository.remote_rest.ShareRouteManager

/**
 * Данные для share-Intent при отправке маршрута другому пользователю.
 *
 * @property text — основной текст сообщения (заголовок + станции + ссылка).
 * @property subject — тема сообщения вида "Маршрут от 17.04.2026 12:30".
 *   Используется email-клиентами (Gmail, Outlook) как Subject.
 *   Мессенджеры (WhatsApp, Telegram) игнорируют — у них нет понятия темы.
 */
data class ShareLinkData(
    val text: String,
    val subject: String,
) {
    companion object {
        /** Формат одинаков для отправки из формы, главного экрана и списка маршрутов. */
        fun fromRoute(route: Route, url: String): ShareLinkData =
            compose(listOf(route), url)

        /** В тексте только маршруты, для которых действительно созданы ссылки. */
        fun fromRoutes(links: List<Pair<Route, String>>): ShareLinkData {
            val shared = links.mapNotNull { (route, url) ->
                ShareRouteManager.parseShareId(url)?.let { route to it }
            }.distinctBy { it.second }
            require(shared.isNotEmpty()) { "No public route links" }
            val ids = shared.map { it.second }
            // Закодированный разделитель не обрывает URL в распознавателях ссылок.
            // Чтение старого и закодированного разделителей уже поддерживается.
            val url = ShareRouteManager.buildShareUrl(ids).replace(",", "%2C")
            return compose(shared.map { it.first }, url)
        }

        private fun compose(routes: List<Route>, url: String): ShareLinkData {
            val single = routes.singleOrNull()
            val title = if (single != null) "Маршрут" else "Маршруты"
            val date = single?.basicData?.timeStartWork?.let { ms ->
                java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(ms))
            }
            val legs = routes.flatMap(::routeLegs).distinct()
            val text = buildString {
                append(title).append(" из приложения «Машинист»")
                if (date != null) append(" от ").append(date)
                append("\nМаршрутов: ").append(routes.size)
                if (legs.isEmpty()) append("\nПлечо: не указано")
                else append(if (legs.size == 1) "\nПлечо: " else "\nПлечи: ")
                    .append(legs.joinToString("; "))
                // Обычный HTTPS в отдельной строке без Markdown и завершающей пунктуации.
                append("\n\nОткрыть в приложении:\n").append(url)
            }
            val subject = if (single == null) "Маршруты (${routes.size})"
            else if (date == null) "Маршрут" else "Маршрут от $date"
            return ShareLinkData(text = text, subject = subject)
        }

        private fun routeLegs(route: Route): List<String> {
            fun label(from: String?, to: String?): String? {
                fun clean(value: String?) = value.orEmpty().trim().replace(Regex("\\s+"), " ")
                val a = clean(from)
                val b = clean(to)
                return "$a — $b".takeIf { a.isNotEmpty() && b.isNotEmpty() && !a.equals(b, ignoreCase = true) }
            }
            val trainLegs = route.trains.mapNotNull { train ->
                val phase = train.servicePhase
                label(phase?.departureStation, phase?.arrivalStation) ?: run {
                    val stations = train.stations.sortedBy { it.orderIndex }.mapNotNull { s ->
                        s.stationName?.takeIf { it.isNotBlank() }
                    }
                    label(stations.firstOrNull(), stations.lastOrNull())
                }
            }
            return trainLegs.ifEmpty {
                route.passengers.mapNotNull { label(it.stationDeparture, it.stationArrival) }
            }
        }
    }
}

/**
 * Создаёт chooser-Intent для share-sheet с темой и текстом.
 * Email-клиенты увидят [ShareLinkData.subject] как тему письма.
 *
 * @param fromActivity true если intent запускается из Activity (контекст Activity),
 *   false — если из Application context (нужен FLAG_ACTIVITY_NEW_TASK).
 */
fun ShareLinkData.toShareIntent(fromActivity: Boolean = false): Intent {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooserTitle = if (subject.startsWith("Маршруты")) {
        "Поделиться маршрутами"
    } else {
        "Поделиться маршрутом"
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle)
    if (!fromActivity) {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return chooser
}

/** Удобный helper — сразу запустить share-sheet из Context. */
fun Context.startShare(data: ShareLinkData) {
    startActivity(data.toShareIntent(fromActivity = this is android.app.Activity))
}
