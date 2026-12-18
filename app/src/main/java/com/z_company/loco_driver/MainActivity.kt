package com.z_company.loco_driver

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.isSystemInDarkTheme
import com.z_company.core.theme.ThemeManager
import com.z_company.core.theme.ThemeMode
import com.z_company.RouteSerializer
import com.z_company.loco_driver.ui.LocoDriverApp
import com.z_company.repository.remote_rest.ShareRouteManager
import com.z_company.loco_driver.ui.rememberLocoDriverAppState
import com.z_company.loco_driver.viewmodel.MainViewModel
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import com.vk.id.VKID
import com.z_company.loco_driver.ui.MigrationRecoveryScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity(), KoinComponent {
    private var pendingDu61Link by mutableStateOf<String?>(null)

    private val mainViewModel: MainViewModel by viewModels()
    private val themeManager: ThemeManager by inject()
    private val autoRecordManager: com.z_company.route.autorecord.AutoRecordManager by inject()

    override fun onStart() {
        super.onStart()
        // АВТО могло «прерваться», потому что процесс поднялся в фоне (службу из фона стартовать нельзя) — возобновляем.
        runCatching { autoRecordManager.onAppForeground() }
    }
    // Включение «АВТО» из виджета: службу геолокации можно стартовать только с экрана приложения.
    private val autoPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { autoRecordManager.enable() }
//    private val payClient: RuStorePayClient by inject()

    // API 31+: системный сплэш — единственный, держим его до готовности приложения.
    @Volatile
    private var minSplashTimePassed = false

    private val isSystemSplashOnly: Boolean
        get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    // Форсируем night/day-конфигурацию активити по выбранной теме ДО создания окна,
    // чтобы системный сплэш (windowSplashScreenBackground) резолвился из values/
    // values-night и не мелькал белый «пустой» экран при тёмной теме на светлой системе.
    override fun attachBaseContext(newBase: Context) {
        val startApp = newBase.applicationContext as? StartApp
        if (startApp?.migrationBootstrapState == MigrationBootstrapState.RECOVERY_REQUIRED) {
            super.attachBaseContext(newBase)
            return
        }
        val night: Int? = when (themeManager.themeMode.value) {
            ThemeMode.MODE_DARK -> Configuration.UI_MODE_NIGHT_YES
            ThemeMode.MODE_LIGHT -> Configuration.UI_MODE_NIGHT_NO
            ThemeMode.MODE_SYSTEM -> null // как в системе — не переопределяем
        }
        if (night == null) {
            super.attachBaseContext(newBase)
            return
        }
        val config = Configuration(newBase.resources.configuration).apply {
            uiMode = night or (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv())
        }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    @OptIn(ExperimentalAnimationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startApp = application as StartApp
        if (startApp.migrationBootstrapState == MigrationBootstrapState.RECOVERY_REQUIRED) {
            showMigrationRecovery(startApp)
            return
        }
        // Сообщаем системе ночной режим приложения, чтобы системный starting-window
        // (первый кадр) красился по ВЫБРАННОЙ теме, а не по настройке телефона.
        // Без этого при «Тёмная» на светлом телефоне первый кадр белый → мелькание.
        // Эффект применяется системой к последующим запускам (persist на уровне ОС).
        applyApplicationNightMode()

        val splashScreen = installSplashScreen()
        if (isSystemSplashOnly) {
            // Android 12+: системный сплэш (лого «M») — ЕДИНСТВЕННЫЙ. Держим его до
            // готовности приложения и затем отдаём сразу в UI (как Google/YouTube) —
            // своего Compose-сплэша нет, поэтому нет перехода/«моргания» между двумя.
            window.decorView.postDelayed({ minSplashTimePassed = true }, 900)
            splashScreen.setKeepOnScreenCondition {
                !(mainViewModel.appInitialized.value && minSplashTimePassed)
            }
        }
        // На API < 31 системную иконку не держим (она пустая) — брендовый сплэш
        // рисует Compose (BrandedSplash) как раньше.
        // Фон окна под выбранную тему, чтобы между системным сплэшем и первым
        // кадром Compose не мелькал «пустой» светлый экран (цвета = BrandedSplash).
        run {
            val dark = themeManager.isDark(themeManager.themeMode.value) ?: run {
                val uiMode = resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK
                uiMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
            val bg = if (dark) 0xFF0F1011.toInt() else 0xFFFFFFFF.toInt()
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg))
        }
        checkIntent(intent)
//        if (savedInstanceState == null) {
//            payClient.getIntentInteractor().proceedIntent(intent)
//        }

        lifecycle.addObserver(mainViewModel)

        enableEdgeToEdge()

        setContent {
            val appState = rememberLocoDriverAppState()
            val pendingImportRoute by mainViewModel.pendingImportRoute.collectAsState()
            val pendingSharedRouteImport by mainViewModel.pendingSharedRouteImport.collectAsState()
            val pendingFormOpen by mainViewModel.pendingFormOpen.collectAsState()
            val pendingNavigateHome by mainViewModel.pendingNavigateHome.collectAsState()
            val pendingNavigateProfile by mainViewModel.pendingNavigateProfile.collectAsState()
            val pendingOpenFormWithId by mainViewModel.pendingOpenFormWithId.collectAsState()
            val pendingOpenTrainWithId by mainViewModel.pendingOpenTrainWithId.collectAsState()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true }
            ) {
            LocoDriverApp(
                appState = appState,
                isShowUpdatePresentation = mainViewModel.showUpdatePresentation,
                pendingImportRoute = pendingImportRoute,
                onConfirmImport = mainViewModel::confirmImportRoute,
                onDismissImport = mainViewModel::dismissImportRoute,
                pendingDu61Link = pendingDu61Link,
                onDismissDu61Link = { pendingDu61Link = null },
                pendingSharedRouteImport = pendingSharedRouteImport,
                onSaveSharedRouteImport = mainViewModel::saveSharedRouteImport,
                onCancelSharedRouteImport = mainViewModel::cancelSharedRouteImport,
                pendingFormOpen = pendingFormOpen,
                onFormOpened = mainViewModel::clearOpenForm,
                pendingNavigateHome = pendingNavigateHome,
                onNavigatedHome = mainViewModel::clearNavigateHome,
                pendingNavigateProfile = pendingNavigateProfile,
                onNavigatedProfile = mainViewModel::clearNavigateProfile,
                pendingOpenFormWithId = pendingOpenFormWithId,
                onFormOpenedWithId = mainViewModel::clearOpenFormWithId,
                pendingOpenTrainWithId = pendingOpenTrainWithId,
                onTrainOpenedWithId = mainViewModel::clearOpenTrainWithId
            )

            // API < 31: брендовый Compose-сплэш поверх приложения (на старых устройствах
            // системный starting-window иконку не показывает — см. res/values/splash.xml).
            // На API 31+ единственный сплэш — системный (лого «M»), Compose-сплэша нет.
            if (!isSystemSplashOnly) {
                val appInitialized by mainViewModel.appInitialized.collectAsState()
                var minTimePassed by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { delay(1500); minTimePassed = true }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !appInitialized || !minTimePassed,
                    enter = androidx.compose.animation.EnterTransition.None,
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(400)),
                ) {
                    val themeMode by themeManager.themeMode.collectAsState()
                    val splashDark = when (themeMode) {
                        ThemeMode.MODE_SYSTEM -> isSystemInDarkTheme()
                        ThemeMode.MODE_DARK -> true
                        ThemeMode.MODE_LIGHT -> false
                    }
                    com.z_company.loco_driver.ui.BrandedSplash(dark = splashDark)
                }
            }

            // Полноэкранное сообщение-«новость при запуске» поверх приложения.
            // announcement != null только после инициализации (см. MainViewModel),
            // поэтому появляется уже после того, как сплэш ушёл.
            val announcement by mainViewModel.announcement.collectAsState()
            announcement?.let { ann ->
                com.z_company.loco_driver.ui.AnnouncementScreen(
                    announcement = ann,
                    onDismiss = mainViewModel::dismissAnnouncement,
                )
            }
            } // Box
        }
        VKID.logsEnabled = BuildConfig.HEAVY_DEBUG_TOOLS
    }

    private fun showMigrationRecovery(startApp: StartApp) {
        setContent {
            var isRetrying by remember { mutableStateOf(false) }
            var isCloudRestoring by remember { mutableStateOf(false) }
            var cloudMessage by remember { mutableStateOf<String?>(null) }
            MigrationRecoveryScreen(
                isRetrying = isRetrying,
                isCloudRestoring = isCloudRestoring,
                cloudRecoveryEnabled = startApp.cloudRecoveryEnabled(),
                cloudMessage = cloudMessage,
                errorCode = startApp.migrationErrorCode(),
                onRetry = {
                    if (!isRetrying) {
                        isRetrying = true
                        lifecycleScope.launch {
                            val recovered = withContext(Dispatchers.IO) {
                                startApp.retryRouteMigration()
                            }
                            if (recovered) recreate() else isRetrying = false
                        }
                    }
                },
                onCloudRestore = {
                    if (!isRetrying && !isCloudRestoring) {
                        isCloudRestoring = true
                        cloudMessage = null
                        lifecycleScope.launch {
                            when (val outcome = withContext(Dispatchers.IO) {
                                startApp.restoreLatestCloudSnapshot()
                            }) {
                                CloudRecoveryOutcome.Success -> recreate()
                                CloudRecoveryOutcome.AuthorizationRequired -> {
                                    cloudMessage = "Для облачного восстановления нужно снова войти в аккаунт."
                                }
                                CloudRecoveryOutcome.SnapshotUnavailable -> {
                                    cloudMessage = "Резервная копия аккаунта не найдена."
                                }
                                is CloudRecoveryOutcome.Failed -> {
                                    cloudMessage = "Не удалось восстановить резервную копию. " +
                                        "Код ошибки: ${outcome.errorCode}"
                                }
                            }
                            isCloudRestoring = false
                        }
                    }
                },
                onClose = ::finishAndRemoveTask,
            )
        }
    }

    /**
     * Прокидывает выбранную тему в системный [UiModeManager] (API 31+), чтобы
     * OS красила starting-window (первый кадр приложения) по нашей теме, а не по
     * настройке телефона. MODE_SYSTEM → следуем телефону (авто).
     */
    private fun applyApplicationNightMode() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        val uiModeManager = getSystemService(android.app.UiModeManager::class.java) ?: return
        val mode = when (themeManager.themeMode.value) {
            ThemeMode.MODE_DARK -> android.app.UiModeManager.MODE_NIGHT_YES
            ThemeMode.MODE_LIGHT -> android.app.UiModeManager.MODE_NIGHT_NO
            ThemeMode.MODE_SYSTEM -> android.app.UiModeManager.MODE_NIGHT_AUTO
        }
        runCatching { uiModeManager.setApplicationNightMode(mode) }
    }

    private fun checkIntent(i: Intent?) {
        val data = i?.data
        // Возврат из оплаты не обрабатывается здесь: оплата идёт через серверный
        // checkout, а подтверждение ловит PaymentReturnChecker при возврате в
        // приложение (прежний возврат встроенного SDK по схеме robokassa:// убран).

        // Deep link: переход на экран Профиль с сайта — locodriver://profile
        if (i?.action == Intent.ACTION_VIEW && data != null &&
            data.scheme == ShareRouteManager.SHARE_SCHEME && data.host == "profile"
        ) {
            mainViewModel.requestNavigateProfile()
            return
        }

        if (i?.action == Intent.ACTION_VIEW && data != null &&
            com.z_company.route.component.servicephase.Du61ShareLink.matches(data.toString())
        ) {
            pendingDu61Link = data.toString()
            return
        }

        // Deep link: публичная ссылка на один или несколько маршрутов.
        //  - https://locodriver.ru/r/{id}?routes={id,id…} (App Link)
        //  - locodriver://share/{id}?routes={id,id…}      (fallback)
        if (i?.action == Intent.ACTION_VIEW && data != null && isShareDeepLink(data)) {
            val shareIds = ShareRouteManager.parseShareIds(data.toString())
            if (shareIds.isNotEmpty()) {
                mainViewModel.handleShareDeepLink(shareIds)
                return
            }
        }

        // Импорт .zroute файла
        if (i?.action == Intent.ACTION_VIEW && data != null) {
            val mimeType = i.type ?: contentResolver.getType(data)
            val isCustomMime = mimeType == "application/vnd.com.z_company.loco_driver.route"
            val isOctetStream = mimeType == "application/octet-stream"
            if (isCustomMime || (isOctetStream && isZrouteFile(data))) {
                importRouteFrom(data)
            }
        }

        // Навигация из виджета → добавить маршрут
        if (i?.getBooleanExtra("widget_add_route", false) == true) {
            mainViewModel.requestOpenForm()
        }

        // Включение «АВТО» из виджета
        if (i?.getBooleanExtra("widget_auto_enable", false) == true) {
            i.removeExtra("widget_auto_enable")
            val missing = autoRecordManager.missingPermissions()
            if (missing.isEmpty()) autoRecordManager.enable() else autoPermissionLauncher.launch(missing)
        }

        // Навигация из виджета → HomeScreen
        if (i?.getBooleanExtra("widget_open_home", false) == true) {
            mainViewModel.requestNavigateHome()
        }

        // Навигация из малого виджета (растянут по ширине) → раздел поезда
        val widgetTrainId = i?.getStringExtra("widget_train_id")
        val widgetTrainBasicId = i?.getStringExtra("widget_basic_id")
        if (!widgetTrainId.isNullOrBlank() && !widgetTrainBasicId.isNullOrBlank()) {
            mainViewModel.requestOpenTrainWithId(widgetTrainId, widgetTrainBasicId)
        }

        // Навигация из малого виджета (растянут по ширине) → текущий маршрут
        val widgetRouteId = i?.getStringExtra("widget_route_id")
        if (!widgetRouteId.isNullOrBlank()) {
            mainViewModel.requestOpenFormWithId(widgetRouteId)
        }
    }

    private fun isShareDeepLink(uri: Uri): Boolean {
        // Кастомная схема: locodriver://share/...
        if (uri.scheme == ShareRouteManager.SHARE_SCHEME &&
            uri.host == ShareRouteManager.SHARE_HOST
        ) return true
        // App Link: https://locodriver.ru/r/...
        val isHttps = uri.scheme == "https" || uri.scheme == "http"
        val isOurHost = uri.host == ShareRouteManager.SHARE_HTTPS_HOST
        val firstSegment = uri.pathSegments.firstOrNull()
        val isSharePath =
            firstSegment == ShareRouteManager.SHARE_HTTPS_PATH ||
                firstSegment == ShareRouteManager.SHARE_HOST
        return isHttps && isOurHost && isSharePath
    }

    private fun isZrouteFile(uri: Uri): Boolean {
        return try {
            val cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            cursor?.use {
                if (it.moveToFirst()) it.getString(0).endsWith(".zroute", ignoreCase = true)
                else false
            } ?: uri.lastPathSegment?.endsWith(".zroute", ignoreCase = true) ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun importRouteFrom(uri: Uri) {
        try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: return
            val route = RouteSerializer.deserialize(json)
            mainViewModel.setPendingImportRoute(route)
        } catch (e: Exception) {
            Log.e("ImportRoute", "Ошибка чтения .zroute файла", e)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        checkIntent(intent)
//        payClient.getIntentInteractor().proceedIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        lifecycle.removeObserver(mainViewModel)
    }

    // Скрытие клавиатуры реализовано через Compose (clearFocusOnTap)
    // а не через dispatchTouchEvent, чтобы не скрывать клавиатуру
    // при нажатии на само поле ввода
}
