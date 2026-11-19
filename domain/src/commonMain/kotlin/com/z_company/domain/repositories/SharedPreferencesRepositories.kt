package com.z_company.domain.repositories

import com.z_company.domain.entities.SchedulePattern
import com.z_company.domain.entities.WorkScheduleProfile
import com.z_company.domain.entities.norma_time.SectionNumberingType
import kotlinx.coroutines.flow.StateFlow

interface SharedPreferencesRepositories {
    fun setLastSyncTimestamp(time: Long)
    fun getLastSyncTimestamp(): Long

    /**
     * Курсор дельта-синхронизации маршрутов — граница «всё до сюда уже получено».
     *
     * Непрозрачная строка сервера, разбирать её на клиенте нельзя. Сохраняется
     * только после того, как ВСЕ страницы дельты обойдены и применены: иначе
     * пропущенный кусок изменений не вернётся уже никогда.
     *
     * Стирается вместе с выходом из аккаунта. Плюс страховка на случай, если
     * стереть забыли: курсор не отправляется, когда локальных маршрутов нет
     * (см. cursorForRequest в data_remote).
     */
    fun getRouteSyncCursor(): String?
    fun setRouteSyncCursor(value: String?)

    /**
     * «Настройки изменены локально и ещё не отправлены на сервер».
     * Ставится при каждом локальном сохранении настроек, снимается после успешной
     * выгрузки. Двусторонняя синхронизация («Синхронизация») пушит настройки на
     * сервер только когда флаг взведён — иначе устройство, не менявшее настройки,
     * не затрёт на сервере более свежие настройки с другого устройства (оно лишь
     * подтянет их). По умолчанию true, чтобы у существующих установок локальные
     * настройки один раз выгрузились при первой же синхронизации (без потери данных).
     */
    fun getSettingsSyncPending(): Boolean
    fun setSettingsSyncPending(value: Boolean)

    /**
     * Паттерны графика мастера «Заполнить месяц» (локально, без синхронизации).
     * Возвращает null, если ещё не сохранялись (мастер засидит дефолты).
     */
    fun getSchedulePatterns(): List<SchedulePattern>?
    fun setSchedulePatterns(patterns: List<SchedulePattern>)
    fun getLastScheduleMonth(): String?
    fun setLastScheduleMonth(value: String)

    /** Индивидуальная продолжительность дней недели; хранится только локально. */
    fun getWorkScheduleProfile(): WorkScheduleProfile
    fun getWorkScheduleProfileFlow(): StateFlow<WorkScheduleProfile>
    fun setWorkScheduleProfile(profile: WorkScheduleProfile)

    fun getOPKeyRobokassa(): String?
    fun setOPKeyRobokassa(opKey: String?)
    fun isMigrated(): Boolean
    fun setIsMigrated(value: Boolean)
    fun isShowUpdatePresentation(): Boolean
    fun enableShowingUpdatePresentation()
    fun getSubscriptionExpiration(): Long
    fun tokenIsChangesHave(): Boolean
    fun tokenIsFirstAppEntry(): Boolean
    fun setSubscriptionExpiration(value: Long)
    fun setTokenIsChangeHave(value: Boolean)
    fun setTokenIsFirstAppEntry(value: Boolean)
    fun tokenIsLoadStationAndLocomotiveSeries(): Boolean
    fun setTokenIsLoadStationAndLocomotiveSeries(value: Boolean)
    /** Разовая чистка обрывков ввода в списке станций уже выполнена. */
    fun isStationFragmentsCleaned(): Boolean
    fun setStationFragmentsCleaned(value: Boolean)
    /**
     * Разовое предзаполнение длины серии локомотива каталогом на этом устройстве выполнено.
     * Флаг локальный: после него пустая длина - сознательная очистка пользователем и
     * предзаполнением (при старте и после слияния с сервером) не восстанавливается.
     */
    fun isLocoLengthPrefilled(): Boolean
    fun setLocoLengthPrefilled(value: Boolean)
    fun toggleStationsSortOrder(value: Boolean)
    fun isReversedSortStationList(): Boolean
    /** Показывать карточки перегонов в списке станций (кнопка над блоком «Маршрут»). */
    fun setShowSegments(value: Boolean)
    fun isShowSegments(): Boolean
    fun toggleInputDieselInKilo(value: Boolean)
    fun isInputDieselInKilo(): Boolean
    fun getSortOption(): String?
    fun setSortOption(value: String)
    fun getSelectedFilters(): Set<String>?
    fun setSelectedFilters(values: Set<String>)
    fun isExpandedView(): Boolean
    fun setIsExpandedView(value: Boolean)
    // Показывать ли объединение смежных плеч «туда → отдых в ПО → обратно» на
    // экране «Все маршруты» (трей с коннектором). По умолчанию включено.
    fun isShowTurnaroundRest(): Boolean
    fun setShowTurnaroundRest(value: Boolean)
    fun toggleShowTravelTime(value: Boolean)
    fun isShowTravelTime(): Boolean

    /**
     * Инфо-окно про оплату недоработки (когда норма не выработана, а средний час
     * не задан). Один раз нажал «Понятно» — больше не показываем.
     */
    fun isUnderworkInfoDismissed(): Boolean
    fun setUnderworkInfoDismissed()
    fun isLocoSectionTimeExpanded(): Boolean
    fun setLocoSectionTimeExpanded(value: Boolean)
    fun isLocoSectionHeatingExpanded(): Boolean
    fun setLocoSectionHeatingExpanded(value: Boolean)
    fun isLocoSectionAuxiliaryExpanded(): Boolean
    fun setLocoSectionAuxiliaryExpanded(value: Boolean)
    fun isLocoSectionStatisticsExpanded(): Boolean
    fun setLocoSectionStatisticsExpanded(value: Boolean)
    fun isShowLocoHeating(): Boolean
    fun setShowLocoHeating(value: Boolean)
    fun isShowLocoAuxiliary(): Boolean
    fun setShowLocoAuxiliary(value: Boolean)
    fun isShowLocoStatistics(): Boolean
    fun setShowLocoStatistics(value: Boolean)
    fun isShowLocoNorma(): Boolean
    fun setShowLocoNorma(value: Boolean)
    fun isShowOtherCurrent(): Boolean
    fun setShowOtherCurrent(value: Boolean)
    fun isLocoSectionNormaExpanded(): Boolean
    fun setLocoSectionNormaExpanded(value: Boolean)

    /** Тип подписи секций для новой формы локомотива без выбранной серии. */
    fun getDefaultLocoSectionNumberingType(): SectionNumberingType
    fun setDefaultLocoSectionNumberingType(value: SectionNumberingType)

    fun isPassenger12hDontAskAgain(): Boolean
    fun setPassenger12hDontAskAgain(value: Boolean)

    /**
     * Выбор нормы приёмки/сдачи в шторке времени: false — «После отстоя без бригады»
     * (по умолчанию), true — «Из рук в руки». Запоминается локально между открытиями.
     */
    fun isLocoNormHandToHand(): Boolean
    fun setLocoNormHandToHand(value: Boolean)
    fun isPassenger12hAutoAccepted(): Boolean
    fun setPassenger12hAutoAccepted(value: Boolean)

    fun getRecentTimes(key: String): List<Long>
    fun addRecentTime(key: String, timeMillis: Long)

    /** Недавние коэффициенты (последние 5), для подсказок в шторке. */
    fun getRecentCoefficients(): List<String>
    fun addRecentCoefficient(value: String)

    /**
     * Последний введённый коэффициент экипировки — подставляется по умолчанию
     * в новую секцию тепловоза. По умолчанию "0.83".
     */
    fun getLastRefuelCoefficient(): String
    fun setLastRefuelCoefficient(value: String)

    /** true = пользователь предпочитает ввод с клавиатуры в системном пикере времени */
    fun isTimePickerKeyboardInput(): Boolean
    fun setTimePickerKeyboardInput(value: Boolean)

    fun isTimezoneMigrationDone(): Boolean
    fun setTimezoneMigrationDone()

    /** Флаг одноразовой миграции отвлечений из MonthOfYear.days → таблицу ReleaseDay */
    fun isReleaseDayMigrationDone(): Boolean
    fun setReleaseDayMigrationDone()

    /** Флаг одноразовой миграции тегов дней из MonthOfYear → ProductionCalendarDay */
    fun isProductionCalendarMigrationDone(): Boolean
    fun setProductionCalendarMigrationDone()

    /** Последний выбранный тип «прочей работы» — подставляется по умолчанию в новую запись. */
    fun getLastOtherWorkType(): String?
    fun setLastOtherWorkType(value: String?)

    /**
     * Номер последнего показанного пользователю сообщения-«новости при запуске»
     * (см. [com.z_company.domain.use_cases.AnnouncementUseCase]).
     * Возвращает -1, если ещё ничего не показывалось (первый запуск/переустановка).
     *
     * Счётчик ведётся отдельно на каждый тип сообщения (`type` —
     * [com.z_company.domain.entities.announcement.Announcement.TYPE_NEWS] /
     * [com.z_company.domain.entities.announcement.Announcement.TYPE_UPDATE]),
     * чтобы новости и обновления показывались независимо и не затирали друг друга.
     * Если для типа ещё ничего не сохранено, реализация возвращает старый общий
     * счётчик (до разделения по типам) — чтобы не показать заново уже виденное.
     */
    fun getLastSeenAnnouncementNumber(type: String): Int
    fun setLastSeenAnnouncementNumber(type: String, value: Int)

    /**
     * Срок подписки (`UserSettings.subscriptionPeriod`, ms epoch), который
     * пользователь уже видел — в диалоге «Платёж принят!» на экране Подписки
     * или в глобальном диалоге об изменении срока. -1 — ещё не отслеживали
     * для этого аккаунта на устройстве: текущее значение запоминается как
     * базовое без диалога (иначе вход в аккаунт с уже оплаченной подпиской
     * выглядел бы как «продление»).
     *
     * Ключ привязан к [userId]: SharedPreferences общие на приложение, а не
     * на аккаунт.
     */
    fun getLastSeenSubscriptionPeriod(userId: String): Long
    fun setLastSeenSubscriptionPeriod(userId: String, value: Long)

    /**
     * `awardedDays` реферальной программы, уже учтённые в
     * [getLastSeenSubscriptionPeriod]: разница с текущим `awardedDays` —
     * бонусные дни, пришедшие в срок после последнего увиденного. Нужна,
     * чтобы бонус не показывался как «Подписка продлена». -1 — неизвестно
     * (не отслеживали или срок только что подтверждён экраном Подписки).
     */
    fun getSubscriptionPeriodReferralDays(userId: String): Int
    fun setSubscriptionPeriodReferralDays(userId: String, value: Int)

    /**
     * Ожидаемая оплата подписки: запись ставится при переходе в оплату и
     * снимается, когда сервер подтвердил срок (или истёк её срок жизни).
     * Переживает выгрузку приложения, пока пользователь в банке. Формат —
     * строка `PendingPayment.encode()` из features/route; null — оплаты нет.
     */
    fun getPendingPayment(): String?
    fun setPendingPayment(value: String?)

    /**
     * Суммарные бонусные дни от реферальной программы (`awardedDays` из
     * `GET /v1/referrals/me`), которые пользователь уже видел. -1 — ещё
     * ни разу не отслеживали на этом устройстве (первый запуск/переустановка);
     * в этом случае диалог о начислении не показываем — просто запоминаем
     * текущее значение как базовое, чтобы не считать «новым» уже имевшийся
     * бонус. Растёт и у пригласившего, и у приглашённого — оба получают
     * награду за один и тот же платёж.
     *
     * Ключ привязан к [userId]: SharedPreferences общие на всё приложение,
     * а не на аккаунт, поэтому без этого счётчик одного пользователя
     * перепутался бы со счётчиком другого при входе под другим аккаунтом
     * на том же устройстве.
     */
    fun getLastSeenReferralAwardedDays(userId: String): Int
    fun setLastSeenReferralAwardedDays(userId: String, value: Int)

    /**
     * Выбранная тема оформления приложения (локально, без синхронизации).
     * Хранится строкой — имя [com.z_company.core.theme.ThemeMode]. null —
     * пользователь ещё не выбирал (по умолчанию — как в системе).
     */
    fun getThemeMode(): String?
    fun setThemeMode(value: String)

    /** Локальный порядок плиток раздела «Текущий маршрут» на Главном экране. */
    fun getCurrentRouteBlockOrder(): List<String>?
    fun setCurrentRouteBlockOrder(order: List<String>)
}
