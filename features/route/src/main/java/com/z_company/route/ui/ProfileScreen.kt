package com.z_company.route.ui

import com.z_company.core.ui.snackbar.showAppNotice
import android.annotation.SuppressLint
import android.content.Intent
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vk.id.onetap.compose.onetap.OneTap
import com.z_company.core.ResultState
import com.z_company.core.ui.component.AsyncData
import com.z_company.core.ui.component.CustomDivider
import com.z_company.core.ui.component.CustomSnackBar
import com.z_company.core.ui.component.GenericLoading
import com.z_company.core.ui.theme.Shapes
import com.z_company.repository.remote_rest.RegistrationState
import com.z_company.route.viewmodel.ProfileDataBanner
import com.z_company.route.viewmodel.ProfileViewModel
import com.z_company.route.viewmodel.dataBanner
import com.z_company.route.component.PullToSyncContainer
import com.z_company.route.component.coachAnchor
import com.z_company.core.util.isEmailValid
import com.z_company.core.util.isVpnActive
import com.z_company.core.util.vpnAwareErrorMessage
import com.z_company.core.util.VPN_ERROR_HINT
import com.z_company.repository.remote_rest.AuthState
import com.z_company.route.R
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.z_company.core.ui.theme.MonoFont
import com.z_company.route.component.AppAlertDialog
import com.z_company.route.component.AppEmailPasswordBottomSheet
import com.z_company.route.component.AppInputBottomSheet
import com.z_company.route.component.OutlinedTextFieldApp
import com.z_company.route.component.SwitchApp
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.input.ImeAction
import com.z_company.repository.remote_rest.ForgotPasswordState
import com.z_company.route.component.AnimationDialog
import com.z_company.route.viewmodel.SyncType
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import com.z_company.route.viewmodel.VkUserInfo
import com.z_company.route.viewmodel.TrashViewModel

const val MIN_LENGTH_PASSWORD = 4

// ── Хелперы редизайна профиля (по референсу android-profile.jsx) ─────
@Composable
private fun ProfileGroupLabel(text: String) {
    Text(
        modifier = Modifier.padding(start = 16.dp, top = 22.dp, bottom = 8.dp),
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ProfileAvatarPlaceholder(size: Dp = 84.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceBright),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.person_24px),
            contentDescription = null,
            modifier = Modifier.size(size * 0.52f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// Мини-бейдж VK перед «Вход через VK ID».
@Composable
private fun VkBadge() {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0xFF0077FF)),
        contentAlignment = Alignment.Center,
    ) {
        Text("VK", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

// Tonal-кнопка единой двусторонней синхронизации с облаком и лоадером.
@Composable
private fun SyncCloudButton(
    iconRes: Int,
    text: String,
    loading: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(Shapes.medium)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), Shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
        } else {
            Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

// Заголовок блока VK, когда вход через VK не выполнен: та же компактная
// строка, что и у привязанного состояния, — аватар 52dp и текст рядом,
// а не столбик по центру во весь экран. Сама кнопка OneTap идёт ниже:
// она брендированная и должна оставаться во всю ширину.
@Composable
private fun VkNotLinkedHeader(linkedOnServer: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ProfileAvatarPlaceholder(size = 52.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = if (linkedOnServer) "VK ID привязан" else "VK ID не привязан",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Подпись нужна только во втором случае: привязка есть, а сессии
            // SDK нет — иначе непонятно, зачем кнопка под уже привязанным VK.
            if (linkedOnServer) {
                Text(
                    text = "Войдите в VK, чтобы показать профиль",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@SuppressLint("CoroutineCreationDuringComposition")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    trashViewModel: TrashViewModel,
    onBillingClick: () -> Unit,
    onOpenTrackHistory: () -> Unit = {},
    onOpenOfflineSections: () -> Unit = {},
    onOpenMyCertificates: () -> Unit = {},
    onOpenDataPrivacy: () -> Unit = {},
    isPullRefreshing: Boolean = false,
    onPullRefresh: () -> Unit = {},
    pullSyncMessage: String? = null,
    onPullSyncMessageShown: () -> Unit = {},
) {
    var showReferrals by rememberSaveable { mutableStateOf(false) }
    // Подсказка на строку «Пригласить друга» (ONBOARDING_MATERIALS §2): один раз; строка есть только в авторизованном профиле.
    val onboardingHints = com.z_company.route.component.rememberOnboardingHints()
    val tracksAnchor = com.z_company.route.component.rememberCoachAnchor()
    val referralAnchor = com.z_company.route.component.rememberCoachAnchor()
    var showTrash by rememberSaveable { mutableStateOf(false) }
    // Рефералы и Корзина открываются поверх хаба Профиля — глубже основного экрана, меню скрыто (SCREEN_SPECS §3.1).
    com.z_company.route.navigation.HideBottomMenu(hide = showReferrals || showTrash)
    if (showReferrals) {
        ReferralScreen(onBack = { showReferrals = false })
        return
    }
    if (showTrash) {
        TrashScreen(viewModel = trashViewModel, onBack = { showTrash = false })
        return
    }
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordConfirmation by rememberSaveable { mutableStateOf("") }

    // Для чего: Чтобы условно рендерить экран профиля или форму входа на основе наличия токена
    val isLoggedIn by viewModel.isLoggedIn.collectAsState()

    // Для чего: Чтобы обрабатывать loading, ошибки и успех авторизации, аналогично обработке в SignInScreen
    val authUiState by viewModel.authUiState.collectAsState()

    // Затем условно рендерить раздел синхронизации (предполагаю, что это часть LazyColumn или Column с sync элементами, например, кнопка "Синхронизировать" или блок "Синхронизация").
    // Изменено: Добавлена переменная hasSubscription и AnimatedVisibility для раздела синхронизации.
    // Для чего: Чтобы скрыть раздел "Синхронизация" если subscriptionPeriod меньше текущего времени (не оплачено). Это предотвращает ручной запуск sync и запись 0 на сервер неоплаченными пользователями.
    val hasSubscription by viewModel.hasSubscription.collectAsState()

    val registeredUiState by viewModel.registeredUiState.collectAsState()
    var isLicenseAgreementAccepted by rememberSaveable {
        mutableStateOf(false)
    }
    var isAcceptedPersonalDataProcessingPolicy by rememberSaveable {
        mutableStateOf(false)
    }
    val uiState by viewModel.uiState.collectAsState()
    val isFirstEntry = viewModel.isFirstAppEntry.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val ctx = LocalContext.current

    val styleData = MaterialTheme.typography.bodyLarge
    val styleHint = MaterialTheme.typography.bodySmall
    val styleTitle = MaterialTheme.typography.titleSmall
    val primaryColor = MaterialTheme.colorScheme.primary

    val paddingBetweenView = 12.dp
    val buttonTextStyle = MaterialTheme.typography.bodySmall

    // Для чего: Чтобы показать экран миграции вместо обычного контента для старых пользователей
    val isMigrated by viewModel.isMigrated.collectAsState()
    val isMigrationNeeded = !isFirstEntry.value && !isMigrated
//
    // Для чего: Чтобы показывать loading с шагами миграции и обрабатывать результат
    val migrationUiState by viewModel.migrationUiState.collectAsState()

    val forgotEmailState by viewModel.forgotEmailState.collectAsState()
    val forgotCooldownSeconds by viewModel.forgotCooldownSeconds.collectAsState()

    LaunchedEffect(forgotEmailState) {
        when (forgotEmailState) {
            is ForgotPasswordState.Initial -> {

            }

            is ForgotPasswordState.Loading -> {
                snackbarHostState.showAppNotice("Отправляем запрос...")
            }

            // 200 — нейтральный ответ. Не раскрываем, зарегистрирован ли email.
            is ForgotPasswordState.Success -> {
                snackbarHostState.showAppNotice(
                    "Если такой email зарегистрирован, мы отправили на него ссылку. " +
                        "Проверьте входящие и папку «Спам».",
                    duration = SnackbarDuration.Long
                )
                viewModel.forgotResetState()
            }

            // 429 — превышен лимит запросов.
            is ForgotPasswordState.RateLimited -> {
                snackbarHostState.showAppNotice("Слишком много попыток, попробуйте позже")
                viewModel.forgotResetState()
            }

            is ForgotPasswordState.Error -> {
                snackbarHostState.showAppNotice(
                    vpnAwareErrorMessage(ctx, (forgotEmailState as ForgotPasswordState.Error).errorMessage)
                )
                viewModel.forgotResetState()
            }
        }
    }

    // Добавлено: Обработка результата миграции
    // Для чего: Чтобы показать сообщение об успешном переносе или ошибке
    LaunchedEffect(migrationUiState.migrationResult) {
        migrationUiState.migrationResult?.let { result ->
            when (result) {
                is ResultState.Success -> {
                    snackbarHostState.showAppNotice(
                        message = "Данные успешно перенесены на новый сервер",
                        duration = SnackbarDuration.Long
                    )
                    viewModel.resetMigrationResult()
                }

                is ResultState.Error -> {
                    snackbarHostState.showAppNotice(
                        message = "Ошибка переноса данных: ${result.entity.message}",
                        duration = SnackbarDuration.Long
                    )
                    viewModel.resetMigrationResult()
                }

                else -> Unit
            }
        }
    }

    // Для чего: Чтобы информировать пользователя об ошибке входа
    LaunchedEffect(authUiState) {
        if (authUiState is AuthState.Error) {
            snackbarHostState.showAppNotice(
                message = vpnAwareErrorMessage(ctx, (authUiState as AuthState.Error).errorMessage),
                duration = SnackbarDuration.Long
            )
            viewModel.resetAuthState() // Сброс состояния после показа ошибки
        }
    }

    // Для чего: Чтобы информировать пользователя об ошибке регистрации
    LaunchedEffect(registeredUiState) {
        if (registeredUiState is RegistrationState.Error) {
            val errorText = if ((registeredUiState as RegistrationState.Error).code == 409) {
                "Пользователь с таким email уже существует"
            } else {
                vpnAwareErrorMessage(ctx, (registeredUiState as RegistrationState.Error).message)
            }
            snackbarHostState.showAppNotice(
                message = errorText,
                duration = SnackbarDuration.Long
            )
            viewModel.resetRegisteredState() // Сброс состояния после показа ошибки
        }
    }

    // Шторка добавления почты и диалог отвязки VK — объявлены здесь, потому что
    // используются и в диалогах ниже, и в шапке профиля.
    var showAddEmailDialog by remember { mutableStateOf(false) }
    var showUnlinkVkDialog by remember { mutableStateOf(false) }

    // Отвязка VK. Для аккаунта без почты это равносильно потере доступа:
    // регистрация через VK создаёт пользователя с пустым паролем, и войти
    // после отвязки будет нечем — поэтому сначала предлагаем добавить почту.
    if (showUnlinkVkDialog) {
        val accountEmail = (uiState.userDetailsState as? ResultState.Success)?.data?.email.orEmpty()
        if (accountEmail.isBlank()) {
            AppAlertDialog(
                onDismissRequest = { showUnlinkVkDialog = false },
                title = "Сначала добавьте почту",
                text = "Аккаунт заведён через VK ID, пароля у него нет — после отвязки " +
                        "войти будет нечем. Добавьте почту и пароль, тогда VK можно будет отвязать.",
                confirmText = "Добавить почту",
                onConfirm = {
                    showUnlinkVkDialog = false
                    showAddEmailDialog = true
                },
                dismissText = "Отмена",
            )
        } else {
            AppAlertDialog(
                onDismissRequest = { showUnlinkVkDialog = false },
                title = "Отвязать VK ID?",
                text = "Вход через VK перестанет работать. Останется вход по почте " +
                        "$accountEmail и паролю, а привязать VK можно будет снова.",
                confirmText = "Отвязать",
                isDestructive = true,
                onConfirm = {
                    showUnlinkVkDialog = false
                    viewModel.removeUsersVKID()
                },
                dismissText = "Отмена",
            )
        }
    }

    // Вход по VK, а аккаунта с этим VK ещё нет (404 vk_user_not_found).
    // Предлагаем создать его тем же нажатием: почта и пароль не нужны —
    // почту можно добавить позже в профиле.
    if (uiState.vkRegistrationOffer) {
        AppAlertDialog(
            onDismissRequest = { viewModel.dismissVkRegistration() },
            title = "Аккаунта с этим VK нет",
            text = "Создать новый аккаунт «Машинист» и войти через VK ID? " +
                    "Почту и пароль можно будет добавить позже в профиле.",
            confirmText = "Создать",
            onConfirm = { viewModel.confirmVkRegistration() },
            dismissText = "Отмена",
        )
    }

    // Для чего: Чтобы ошибка привязки VK ID (например, 409 — VK уже привязан
    // к другому аккаунту) доходила до пользователя, а не только до лога.
    LaunchedEffect(uiState.vkLinkMessage) {
        uiState.vkLinkMessage?.let { message ->
            snackbarHostState.showAppNotice(
                message = message,
                duration = SnackbarDuration.Long
            )
            viewModel.clearVkLinkMessage()
        }
    }

    // Snackbar на ошибки/успех загрузки-выгрузки
    LaunchedEffect(uiState.uploadState) {
        uiState.uploadState?.let { state ->
            when (state) {
                is ResultState.Error -> {
                    snackbarHostState.showAppNotice("Ошибка выгрузки данных.\n${state.entity.message}")
                    viewModel.resetUploadState()
                }

                is ResultState.Success -> {
                    val message = if (state.data == 0) {
                        "Все маршруты синхронизированы"
                    } else {
                        "Маршруты успешно сохранены на сервере. (${state.data})"
                    }
                    snackbarHostState.showAppNotice(message)
                    viewModel.resetUploadState()
                }

                else -> Unit
            }
        }
    }

    LaunchedEffect(uiState.downloadState) {
        uiState.downloadState?.let { state ->
            when (state) {
                is ResultState.Error -> {
                    snackbarHostState.showAppNotice("Ошибка загрузки данных.\n${state.entity.message}")
                    viewModel.resetDownloadState()
                }

                is ResultState.Success -> {
                    snackbarHostState.showAppNotice("Маршруты загружены. (${state.data})")
                    viewModel.resetDownloadState()
                }

                else -> Unit
            }
        }
    }
    // Для чего: Чтобы вынести показ snackbar за пределы диалога — так snackbar отобразится на основном экране ПОСЛЕ закрытия диалога, и не исчезнет сразу.
    var showSuccessSnackbar by remember { mutableStateOf(false) }

// Изменено: Добавил LaunchedEffect вне диалога для показа snackbar при успехе.
// Для чего: Реагирует на флаг showSuccessSnackbar — показывает snackbar после закрытия диалога, затем сбрасывает флаг. Это решает проблему исчезновения toast сразу после закрытия.
    LaunchedEffect(showSuccessSnackbar) {
        if (showSuccessSnackbar) {
            snackbarHostState.showAppNotice("Email успешно изменён")
            showSuccessSnackbar = false
        }
    }

    var showEditEmailDialog by remember { mutableStateOf(false) }


    if (showEditEmailDialog) {
        // Состояние из ViewModel
        val updateEmailState by viewModel.uiState
            .map { it.updateEmailState }
            .collectAsState(initial = null)

        // Локальная ошибка — показываем под полем
        var errorMessage by remember { mutableStateOf<String?>(null) }

        // Сброс состояния при открытии шторки
        LaunchedEffect(Unit) {
            viewModel.resetUpdateEmailState()
            errorMessage = null
        }

        // Реакция на результат запроса
        LaunchedEffect(updateEmailState) {
            updateEmailState?.let { state ->
                when (state) {
                    is ResultState.Success -> {
                        errorMessage = null
                        viewModel.resetUpdateEmailState()
                        showEditEmailDialog = false           // Закрываем диалог
                        showSuccessSnackbar = true
                    }

                    is ResultState.Error -> {
                        errorMessage = state.entity.message   // Показываем ошибку под полем
                        viewModel.resetUpdateEmailState()
                    }

                    else -> {} // Loading — ничего не делаем
                }
            }
        }

        AppInputBottomSheet(
            onDismissRequest = {
                showEditEmailDialog = false
                viewModel.resetUpdateEmailState()
            },
            title = "Новый email",
            initialValue = viewModel.currentEmail,
            onConfirm = { viewModel.updateEmail(it) },
            keyboardType = KeyboardType.Email,
            isValid = { it.isEmailValid() },
            errorText = errorMessage,
            isLoading = updateEmailState is ResultState.Loading,
            onValueChange = { errorMessage = null },
        )
    }

    // Аккаунт заведён через VK ID: почты и пароля нет, войти можно только
    // через VK. Здесь их добавляют, чтобы доступ не держался на одной привязке.
    if (showAddEmailDialog) {
        val addEmailState = uiState.addEmailState
        var addEmailError by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(Unit) {
            viewModel.resetAddEmailState()
            addEmailError = null
        }

        LaunchedEffect(addEmailState) {
            when (addEmailState) {
                is ResultState.Success -> {
                    addEmailError = null
                    viewModel.resetAddEmailState()
                    showAddEmailDialog = false
                    snackbarHostState.showAppNotice("Почта добавлена — теперь можно входить и по паролю")
                }

                is ResultState.Error -> {
                    addEmailError = addEmailState.entity.message
                    viewModel.resetAddEmailState()
                }

                else -> {}
            }
        }

        AppEmailPasswordBottomSheet(
            onDismissRequest = {
                showAddEmailDialog = false
                viewModel.resetAddEmailState()
            },
            title = "Добавить почту",
            hint = "Сейчас в аккаунт можно войти только через VK ID. " +
                    "Почта с паролем — второй способ входа на случай, если привязка VK отвалится.",
            onConfirm = { email, password -> viewModel.addEmail(email, password) },
            confirmText = "Добавить",
            isEmailValid = { it.isEmailValid() },
            minPasswordLength = MIN_LENGTH_PASSWORD,
            errorText = addEmailError,
            isLoading = addEmailState is ResultState.Loading,
        )
    }

    SyncProgressDialog(
        onCancel = viewModel::cancelSync,
        showDialog = uiState.showSyncDialog,
        isSyncSuccess = uiState.isSyncSuccess,
        isSyncComplete = uiState.isSyncComplete,
        syncType = uiState.syncType,
        progressMap = when (uiState.syncType) {
            SyncType.Upload -> uiState.syncUploadProgress
            SyncType.Download -> uiState.syncDownloadProgress
            SyncType.Sync -> uiState.syncProgress
            null -> emptyMap()
        },
        syncRouteErrors = uiState.syncRouteErrors,
        syncRoutesTotalAttempted = uiState.syncRoutesTotalAttempted,
        syncRoutesSavedCount = uiState.syncRoutesSavedCount,
        userId = uiState.syncReportUserId,
        isNetworkError = uiState.isNetworkError,
        isSessionExpired = uiState.isSessionExpired,
        onDismiss = viewModel::resetSyncState
    )

    Scaffold(
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                CustomSnackBar(snackBarData = data)
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            // Локальные данные показываются сразу; сеть (профиль, покупки) догружается с баннером. Заглушка - только пока читается локальная сессия.
            if (!uiState.sessionChecked) {
                GenericLoading("Открываем профиль...")
            } else {
                // Миграция
                if (isMigrationNeeded) {
                    val isMigrating = migrationUiState.isMigrating
                    val migrationResult = migrationUiState.migrationResult

                    when {
                        isMigrating -> {
                            // Показываем прогресс-бары вместо элементов формы
                            // Изменено: Показываем два прогресс-бара с процентами для маршрутов и настроек
                            // Для чего: Чтобы пользователь видел процесс загрузки с визуализацией прогресса
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "Переносим данные на отечественный сервер",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(bottom = 24.dp)
                                )

                                Text(
                                    text = migrationUiState.migrationStep,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(bottom = 16.dp)
                                )

                                // Прогресс маршрутов
                                val (saved, total) = migrationUiState.routesProgress
                                val progress =
                                    if (total > 0) saved.toFloat() / total.toFloat() else 0f
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(12.dp)
                                        .padding(vertical = 8.dp),
                                    trackColor = MaterialTheme.colorScheme.secondaryContainer
                                )
                                Text(
                                    text = "Загружено $saved из $total",
                                    style = MaterialTheme.typography.bodyMedium
                                )

                                // Прогресс настроек
                                LinearProgressIndicator(
                                    progress = { migrationUiState.settingsProgress / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(12.dp)
                                        .padding(vertical = 8.dp),
                                    trackColor = MaterialTheme.colorScheme.secondaryContainer
                                )
                                Text(
                                    text = "Настройки: ${migrationUiState.settingsProgress}%",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }

                        migrationResult is ResultState.Success -> {
                            // Успешный перенос — показываем сообщение и кнопку "Продолжить работу"
                            // Изменено: Добавлен экран успеха с кнопкой
                            // Для чего: Чтобы пользователь мог вручную подтвердить завершение и скрыть миграцию навсегда
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.check_circle_24px),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.size(64.dp)
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "Данные успешно перенесены!",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(24.dp))
                                Button(
                                    onClick = { viewModel.completeMigration() },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(text = "Продолжить работу", style = styleData)
                                }
                            }

                        }

                        else -> {
                            // Миграционный UI: Форма регистрации по умолчанию (login = false), плюс процесс миграции
                            var email by rememberSaveable { mutableStateOf("") }
                            var password by rememberSaveable { mutableStateOf("") }
                            var passwordVisible by rememberSaveable { mutableStateOf(false) }

                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // Логотип «М»
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .background(
                                            MaterialTheme.colorScheme.primary,
                                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "М",
                                        style = MaterialTheme.typography.headlineLarge,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "Вход в Машинист",
                                    style = MaterialTheme.typography.headlineMedium,
                                    modifier = Modifier.padding(bottom = 16.dp)
                                )
                                Text(
                                    text = "Пожалуйста, введите ваш email или войдите с VK ID.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(bottom = 24.dp)
                                )

                                OneTap(
                                    modifier = Modifier
                                        .fillMaxWidth(),
                                    onAuth = { _, accessToken ->
                                        val vkId = accessToken.userID.toString()
                                        val email = accessToken.userData.email ?: ""
                                        viewModel.registeredUserByVKIDForMigration(
                                            vkid = vkId,
                                            vkAccessToken = accessToken.token,
                                            email = email
                                        )
                                    },
                                    onFail = { oneTapAuth, vkIdAuthFail ->
                                        Log.d("zzz", "onFail migration $oneTapAuth ${vkIdAuthFail.description}")
                                        reportVkIdFail("migration", vkIdAuthFail.description)
                                    },
                                    signInAnotherAccountButtonEnabled = true,
                                )

                                Spacer(
                                    modifier = Modifier
                                        .height(12.dp)
                                )
                                Text(
                                    modifier = Modifier
                                        .fillMaxWidth(),
                                    textAlign = TextAlign.Center,
                                    text = "или",
                                    style = styleHint
                                )


                                Spacer(
                                    modifier = Modifier
                                        .height(12.dp)
                                )

                                OutlinedTextFieldApp(
                                    value = email,
                                    onValueChange = { email = it },
                                    placeholder = { Text(text = "email", style = styleData) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = paddingBetweenView),
                                    singleLine = true,
                                    textStyle = styleData,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                                )


                                AnimatedVisibility(
                                    visible = email.isEmailValid(),
                                    enter = slideInVertically(animationSpec = tween(durationMillis = 300))
                                            + fadeIn(animationSpec = tween(durationMillis = 300)) +
                                            expandVertically(animationSpec = tween(durationMillis = 300)) +
                                            expandVertically(animationSpec = tween(durationMillis = 300)),
                                    exit = slideOutVertically(animationSpec = tween(durationMillis = 300))
                                            + fadeOut(animationSpec = tween(durationMillis = 300)) +
                                            shrinkVertically(animationSpec = tween(durationMillis = 300))
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextFieldApp(
                                            value = password,
                                            onValueChange = { password = it },
                                            placeholder = {
                                                Text(
                                                    text = "пароль",
                                                    style = styleData
                                                )
                                            },
                                            modifier = Modifier
                                                .padding(top = paddingBetweenView)
                                                .fillMaxWidth(),
                                            singleLine = true,
                                            textStyle = styleData,
                                            supportingText = {
                                                if (password.isNotEmpty() && password.length < MIN_LENGTH_PASSWORD) {
                                                    Text(
                                                        text = "Минимум $MIN_LENGTH_PASSWORD символа",
                                                        style = styleHint
                                                    )
                                                }
                                            },
                                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                            trailingIcon = {
                                                val image = if (passwordVisible)
                                                    R.drawable.outline_visibility_24
                                                else R.drawable.outline_visibility_off_24

                                                val description =
                                                    if (passwordVisible) "Скрыть пароль" else "Показать пароль"

                                                IconButton(onClick = {
                                                    passwordVisible = !passwordVisible
                                                }) {
                                                    Icon(
                                                        painter = painterResource(id = image),
                                                        description
                                                    )
                                                }
                                            },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                                        )


                                        Text(
                                            text = "Если не помните ваш пороль, можете указать новый или использовать VK ID",
                                            style = styleHint,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                    }
                                }

                                // Кнопка "Далее"
                                val text = "Далее"
                                AnimatedVisibility(
                                    visible = password.length >= MIN_LENGTH_PASSWORD && email.isEmailValid(),
                                    enter = slideInVertically(animationSpec = tween(durationMillis = 300))
                                            + fadeIn(animationSpec = tween(durationMillis = 300)),
                                    exit = slideOutVertically(animationSpec = tween(durationMillis = 300))
                                            + fadeOut(animationSpec = tween(durationMillis = 300)) +
                                            shrinkVertically(animationSpec = tween(durationMillis = 300))
                                ) {
                                    Button(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = paddingBetweenView),
                                        onClick = {
                                            viewModel.registeredUserByEmailForMigration(
                                                email,
                                                password
                                            )
                                        },
                                        shape = Shapes.medium,
                                        elevation = ButtonDefaults.elevatedButtonElevation(
                                            defaultElevation = 1.dp
                                        ),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                            disabledContainerColor = MaterialTheme.colorScheme.surface,
                                        )
                                    ) {
                                        Text(
                                            text = text,
                                            style = buttonTextStyle,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // Профиль
                else if (isLoggedIn) {
                    PullToSyncContainer(
                        isRefreshing = isPullRefreshing || uiState.isRefreshing,
                        onRefresh = onPullRefresh,
                        message = pullSyncMessage,
                        onMessageShown = onPullSyncMessageShown,
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .testTag("profile_lazy_column")
                        ) {
                            // Баннер: сеть ещё грузится / нет сети (показаны сохранённые данные)
                            uiState.dataBanner(isLoggedIn)?.let { banner ->
                                item(key = "profile_data_banner") {
                                    val vpn = remember(banner) { banner == ProfileDataBanner.OFFLINE && isVpnActive(ctx) }
                                    Column(
                                        Modifier.fillMaxWidth().padding(bottom = 8.dp).background(MaterialTheme.colorScheme.primaryContainer, Shapes.medium).padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            if (banner == ProfileDataBanner.LOADING) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Text(banner.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                            if (banner == ProfileDataBanner.OFFLINE) {
                                                Text("Повторить", Modifier.clickable { viewModel.refresh() }.padding(6.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary)
                                            }
                                        }
                                        if (vpn) Text(VPN_ERROR_HINT, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            // Заголовок «Профиль»
                            item {
                                Text(
                                    modifier = Modifier.padding(
                                        start = 16.dp,
                                        top = 8.dp,
                                        bottom = 16.dp,
                                    ),
                                    text = "Профиль",
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            // ===================== ШАПКА ПРОФИЛЯ =====================
                            item {
                                // одна карточка профиля: шапка (VK/имя) и почта, один индикатор загрузки
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .shadow(1.dp, Shapes.medium)
                                        .background(MaterialTheme.colorScheme.secondary, Shapes.medium),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 14.dp, horizontal = 16.dp),
                                    ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AsyncData(
                                            resultState = uiState.vkUserState,
                                            loadingContent = { CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp) },
                                            errorContent = {
                                                VkNotLinkedHeader(
                                                    linkedOnServer = !(uiState.userDetailsState as? ResultState.Success)
                                                        ?.data?.vkId.isNullOrEmpty()
                                                )
                                                OneTap(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    onAuth = { _, accessToken ->
                                                        viewModel.attachVKID(
                                                            vkid = accessToken.userID.toString(),
                                                            vkAccessToken = accessToken.token
                                                        )
                                                    },
                                                    onFail = { _, f ->
                                                        reportVkIdFail("link", f.description)
                                                        scope.launch { snackbarHostState.showAppNotice("Ошибка привязки VK: ${f.description}") }
                                                    },
                                                    signInAnotherAccountButtonEnabled = true,
                                                )
                                            }
                                        ) { vkUser ->
                                            val serverVkId = (uiState.userDetailsState as? ResultState.Success)?.data?.vkId
                                            val isVkLinkedOnServer = !serverVkId.isNullOrEmpty()
                                            if (vkUser != null) {
                                                // Вход выполнен — подпись «Вход через VK ID» не нужна,
                                                // полезнее видеть сам номер. Отвязка уезжает вправо,
                                                // чтобы не разрывать карточку по вертикали.
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                                ) {
                                                    if (vkUser.photoUrl != null) {
                                                        AsyncImage(
                                                            model = vkUser.photoUrl,
                                                            contentDescription = null,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier
                                                                .size(52.dp)
                                                                .clip(CircleShape),
                                                        )
                                                    } else {
                                                        ProfileAvatarPlaceholder(size = 52.dp)
                                                    }
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                                    ) {
                                                        Text(
                                                            text = vkUser.name,
                                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                                            color = MaterialTheme.colorScheme.primary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        ) {
                                                            VkBadge()
                                                            Text(
                                                                text = serverVkId.orEmpty(),
                                                                fontFamily = MonoFont,
                                                                fontSize = 13.sp,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                    }
                                                    if (isVkLinkedOnServer) {
                                                        Text(
                                                            text = "Отвязать",
                                                            style = styleHint,
                                                            color = MaterialTheme.colorScheme.error,
                                                            maxLines = 1,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .clickable { showUnlinkVkDialog = true }
                                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                                        )
                                                    }
                                                }
                                            } else {
                                                VkNotLinkedHeader(linkedOnServer = isVkLinkedOnServer)
                                                OneTap(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    onAuth = { _, accessToken ->
                                                        val vkId = accessToken.userID.toString()
                                                        if (isVkLinkedOnServer) {
                                                            // Аккаунт уже привязан на сервере — сетевого запроса нет,
                                                            // только локальный признак, токен не нужен.
                                                            viewModel.onVkAuthForLinkedAccount(vkId)
                                                        } else {
                                                            viewModel.attachVKID(
                                                                vkid = vkId,
                                                                vkAccessToken = accessToken.token
                                                            )
                                                        }
                                                    },
                                                    onFail = { _, f ->
                                                        reportVkIdFail("link", f.description)
                                                        scope.launch { snackbarHostState.showAppNotice("Ошибка привязки VK: ${f.description}") }
                                                    },
                                                    signInAnotherAccountButtonEnabled = true,
                                                )
                                            }
                                        }
                                        // Отвязка доступна и без активной сессии VK SDK: смотрим на
                                        // признак с сервера, а не на то, отдал ли VK профиль. Когда
                                        // профиль VK загружен, отвязка живёт в самой строке — здесь
                                        // остаётся только запасной вариант.
                                        val vkLinkedOnServer =
                                            !(uiState.userDetailsState as? ResultState.Success)?.data?.vkId.isNullOrEmpty()
                                        val vkProfileShown =
                                            (uiState.vkUserState as? ResultState.Success)?.data != null
                                        if (vkLinkedOnServer && !vkProfileShown) {
                                            Text(
                                                text = "Отвязать VK ID",
                                                style = styleHint,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { showUnlinkVkDialog = true }
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                            )
                                        }
                                    }
                                }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                                    Box(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)) {
                                    AsyncData(
                                        resultState = uiState.userDetailsState,
                                        loadingContent = { if (uiState.vkUserState !is ResultState.Loading) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) },
                                        errorContent = { Text("Ошибка загрузки", style = styleData, color = primaryColor) }
                                    ) { user ->
                                        user?.let {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(MaterialTheme.colorScheme.surfaceBright),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(painterResource(R.drawable.ic_mail_24), null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
                                                }
                                                // Аккаунт, заведённый через VK ID: почты и пароля нет,
                                                // войти можно только через VK. Предлагаем добавить их,
                                                // чтобы доступ не зависел от одной привязки.
                                                val hasEmail = it.email.isNotBlank()
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = if (hasEmail) it.email else "Почта не добавлена",
                                                        style = styleData,
                                                        color = if (hasEmail) primaryColor
                                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (!hasEmail) {
                                                        Text(
                                                            text = "Вход только через VK ID",
                                                            style = styleHint,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                }
                                                if (hasEmail) {
                                                    IconButton(onClick = { showEditEmailDialog = true }) {
                                                        Icon(painterResource(com.z_company.core.R.drawable.ic_edit), contentDescription = "Изменить почту", tint = MaterialTheme.colorScheme.tertiary)
                                                    }
                                                } else {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(12.dp))
                                                            .background(MaterialTheme.colorScheme.surfaceBright)
                                                            .clickable { showAddEmailDialog = true }
                                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                                    ) {
                                                        Text(
                                                            text = "Добавить",
                                                            style = styleData,
                                                            color = MaterialTheme.colorScheme.tertiary,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    }
                                }
                            }

                            // ===================== ПОДПИСКА =====================
                            item {
                                ProfileGroupLabel("ПОДПИСКА")
                                val onCard = if (hasSubscription) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .shadow(1.dp, Shapes.medium)
                                        .background(
                                            if (hasSubscription) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                            Shapes.medium,
                                        )
                                        .clickable { onBillingClick() }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (hasSubscription) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.12f)
                                                else MaterialTheme.colorScheme.surfaceBright
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_pro_crown),
                                            contentDescription = null,
                                            modifier = Modifier.size(24.dp),
                                            tint = if (hasSubscription) onCard else MaterialTheme.colorScheme.tertiary,
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                "Машинист Pro",
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = onCard,
                                            )
                                            // Бейдж «АКТИВНА» — только при обычном шрифте: при крупном он
                                            // сжимал и обрезал название; статус активности и так виден по
                                            // сроку действия ниже.
                                            if (hasSubscription && LocalDensity.current.fontScale <= 1.15f) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(MaterialTheme.colorScheme.surfaceTint.copy(alpha = 0.16f))
                                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                                ) {
                                                    Text("АКТИВНА", fontFamily = MonoFont, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.surfaceTint, maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                        AsyncData(
                                            resultState = uiState.purchasesEndTime,
                                            loadingContent = { },
                                            errorContent = { },
                                        ) { purchaseInfo ->
                                            Text(
                                                text = if (hasSubscription) "$purchaseInfo" else "Оформить подписку — откроется больше возможностей",
                                                style = styleHint,
                                                color = if (hasSubscription) onCard.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                        }
                                    }
                                    Icon(
                                        painterResource(com.z_company.core.R.drawable.keyboard_arrow_right_24px),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = onCard.copy(alpha = 0.5f),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                DisposableEffect(Unit) { onDispose { referralAnchor.bounds = null } }
                                val autoManager: com.z_company.route.autorecord.AutoRecordManager = org.koin.compose.koinInject()
                                val autoOn by autoManager.state.collectAsState()
                                if (com.z_company.domain.onboarding.OnboardingHints.canShow(
                                        id = com.z_company.domain.onboarding.HintId.PROFILE_REFERRAL,
                                        shown = onboardingHints.shown,
                                        homeReached = onboardingHints.homeReached,
                                        recording = autoOn.enabled,
                                        blocked = showReferrals || showTrash,
                                        authorized = true,
                                    )
                                ) {
                                    com.z_company.route.component.CoachMarkPopup(
                                        anchor = referralAnchor.bounds,
                                        title = com.z_company.domain.onboarding.OnboardingHints.TITLE_PROFILE_REFERRAL,
                                        text = com.z_company.domain.onboarding.OnboardingHints.TEXT_PROFILE_REFERRAL,
                                        onDismiss = { onboardingHints.markShown(com.z_company.domain.onboarding.HintId.PROFILE_REFERRAL) },
                                        tag = "coach_profile_referral",
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .coachAnchor(referralAnchor)
                                        .shadow(1.dp, Shapes.medium)
                                        .background(MaterialTheme.colorScheme.secondary, Shapes.medium)
                                        .clickable {
                                            onboardingHints.markShown(com.z_company.domain.onboarding.HintId.PROFILE_REFERRAL)
                                            showReferrals = true
                                        }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surfaceBright),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.card_giftcard_24px),
                                            contentDescription = null,
                                            modifier = Modifier.size(21.dp),
                                            tint = MaterialTheme.colorScheme.tertiary,
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("Пригласить друга", style = styleData, color = primaryColor)
                                        Text("Получите бесплатные дни обслуживания", style = styleHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(
                                        painterResource(com.z_company.core.R.drawable.keyboard_arrow_right_24px),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            // ===================== СИНХРОНИЗАЦИЯ =====================
                            item {
                                ProfileGroupLabel("СИНХРОНИЗАЦИЯ")
                                if (hasSubscription) {
                                    SyncCloudButton(
                                        iconRes = R.drawable.sync_24px,
                                        text = "Синхронизация",
                                        loading = uiState.showSyncDialog && !uiState.isSyncComplete,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = viewModel::startSync,
                                    )
                                    uiState.updateAt?.let { timeInMillis ->
                                        val textSyncDate = uiState.dateAndTimeConverter?.getDateAndTime(timeInMillis) ?: ""
                                        Text(
                                            text = "Последняя синхронизация: $textSyncDate",
                                            style = styleHint,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(start = 4.dp, top = 10.dp),
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = uiState.downloadRouteProgress != null,
                                        enter = fadeIn() + expandVertically(),
                                        exit = fadeOut() + shrinkVertically(),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 12.dp)
                                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                                                .padding(16.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            val (saved, total) = uiState.downloadRouteProgress ?: (0 to 0)
                                            Text(
                                                text = "Загрузка маршрутов: $saved из $total",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            LinearProgressIndicator(
                                                progress = if (total > 0) saved.toFloat() / total.toFloat() else 0f,
                                                modifier = Modifier.fillMaxWidth(),
                                                color = MaterialTheme.colorScheme.primary,
                                                trackColor = MaterialTheme.colorScheme.surface,
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        modifier = Modifier.padding(start = 16.dp, top = 4.dp),
                                        text = "Раздел синхронизации доступен после оплаты подписки.",
                                        style = styleHint,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            item {
                                val trashState by trashViewModel.uiState.collectAsState()
                                ProfileGroupLabel("ДАННЫЕ")
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .shadow(1.dp, Shapes.medium)
                                        .background(MaterialTheme.colorScheme.secondary, Shapes.medium),
                                ) {
                                    // Сначала «Пригласить друга» (если ещё не показана), затем эта подсказка.
                                    val referralPending = com.z_company.domain.onboarding.HintId.PROFILE_REFERRAL.key !in onboardingHints.shown
                                    Box(Modifier.coachAnchor(tracksAnchor)) {
                                    ProfileDataRow(
                                        iconRes = R.drawable.outline_history_24,
                                        title = "Мои треки",
                                        subtitle = "История записанных поездок",
                                        titleStyle = styleData,
                                        subtitleStyle = styleHint,
                                        titleColor = primaryColor,
                                        onClick = {
                                            onboardingHints.markShown(com.z_company.domain.onboarding.HintId.PROFILE_TRACKS)
                                            onOpenTrackHistory()
                                        },
                                    )
                                    }
                                    com.z_company.route.component.OnceCoachMark(
                                        id = com.z_company.domain.onboarding.HintId.PROFILE_TRACKS,
                                        anchor = tracksAnchor,
                                        title = com.z_company.domain.onboarding.OnboardingHints.TITLE_PROFILE_TRACKS,
                                        text = com.z_company.domain.onboarding.OnboardingHints.TEXT_PROFILE_TRACKS,
                                        store = onboardingHints,
                                        blocked = referralPending || showReferrals || showTrash,
                                    )
                                    ProfileDataDivider()
                                    ProfileDataRow(
                                        iconRes = R.drawable.ic_card_pdf,
                                        title = "Мои справки ВУ-45",
                                        subtitle = "Сохранённые справки о тормозах",
                                        titleStyle = styleData,
                                        subtitleStyle = styleHint,
                                        titleColor = primaryColor,
                                        onClick = onOpenMyCertificates,
                                    )
                                    ProfileDataDivider()
                                    ProfileDataRow(
                                        iconRes = R.drawable.ic_offline_24px,
                                        title = "Скачанные участки",
                                        subtitle = "Профиль пути, станции и светофоры на телефоне",
                                        titleStyle = styleData,
                                        subtitleStyle = styleHint,
                                        titleColor = primaryColor,
                                        onClick = onOpenOfflineSections,
                                    )
                                    ProfileDataDivider()
                                    ProfileDataRow(
                                        iconRes = R.drawable.outline_visibility_24,
                                        title = "Данные и конфиденциальность",
                                        subtitle = "Треки и история поездок",
                                        titleStyle = styleData,
                                        subtitleStyle = styleHint,
                                        titleColor = primaryColor,
                                        onClick = onOpenDataPrivacy,
                                    )
                                    ProfileDataDivider()
                                    ProfileDataRow(
                                        iconRes = R.drawable.delete_24px,
                                        title = "Корзина маршрутов",
                                        subtitle = "${trashState.routes.size} ${trashPluralRu(trashState.routes.size, "маршрут", "маршрута", "маршрутов")}",
                                        titleStyle = styleData,
                                        subtitleStyle = styleHint,
                                        titleColor = primaryColor,
                                        onClick = { showTrash = true },
                                    )
                                }
                            }

                            // ===================== ВЫХОД =====================
                            item {
                                OutlinedButton(
                                    onClick = { viewModel.logOut() },
                                    modifier = Modifier
                                        .padding(top = 22.dp)
                                        .fillMaxWidth()
                                        .height(50.dp),
                                    shape = Shapes.medium,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                ) {
                                    Text(
                                        "Выйти из аккаунта",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                }
                            }
                            item { Spacer(modifier = Modifier.height(24.dp)) }
                        }
                    }
                }
                // Вход
                else {
                    // Изменено: Добавлен раздел для входа, если пользователь не залогинен
                    // Для чего: Чтобы показать форму входа с OneTap, полями email/password, кнопкой "Войти" и "Не помню пароль", аналогично SignInScreen
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .imePadding()
                            .padding(16.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        var passwordVisible by remember { mutableStateOf(false) }
                        var passwordConfirmationVisible by remember { mutableStateOf(false) }
                        var login by remember { mutableStateOf(!viewModel.isFirstAppEntry.value) }

                        val paddingBetweenView = 12.dp
                        val dataStyle = MaterialTheme.typography.bodyLarge
                        val hintStyle = MaterialTheme.typography.bodySmall
                        val buttonTextStyle = MaterialTheme.typography.bodySmall

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 2.dp),

                            ) {
                            Text(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = paddingBetweenView * 2),
                                text = "Добро пожаловать!",
                                color = primaryColor,
                                style = MaterialTheme.typography.titleMedium
                            )


                            val colorTextLogin =
                                if (login) primaryColor else primaryColor.copy(alpha = 0.5f)
                            val colorTextSignin =
                                if (!login) primaryColor else primaryColor.copy(alpha = 0.5f)
                            SwitchApp(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = paddingBetweenView * 5),
                                checked = login,
                                onCheckedChange = { login = !login },
                                positiveContent = {
                                    Text(
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 8.dp
                                        ),
                                        text = "Вход",
                                        style = styleData,
                                        color = colorTextLogin
                                    )
                                },
                                negativeContent = {
                                    Text(
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 8.dp
                                        ),
                                        text = "Регистрация",
                                        style = styleData,
                                        color = colorTextSignin
                                    )
                                },
                            )

                            OutlinedTextFieldApp(
                                value = email,
                                onValueChange = { email = it },
                                placeholder = { Text(text = "email", style = dataStyle) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = paddingBetweenView * 2),
                                singleLine = true,
                                textStyle = dataStyle,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                            )


                            OutlinedTextFieldApp(
                                value = password,
                                onValueChange = { password = it },
                                placeholder = { Text(text = "пароль", style = dataStyle) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                textStyle = dataStyle,
                                supportingText = {
                                    if (password.isNotEmpty() && password.length < MIN_LENGTH_PASSWORD) {
                                        Text(
                                            text = "Минимум $MIN_LENGTH_PASSWORD символа",
                                            style = hintStyle
                                        )
                                    }
                                },
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    val image = if (passwordVisible)
                                        R.drawable.outline_visibility_24
                                    else R.drawable.outline_visibility_off_24

                                    val description =
                                        if (passwordVisible) "Скрыть пароль" else "Показать пароль"

                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            painter = painterResource(id = image),
                                            contentDescription = description
                                        )
                                    }
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                            )

                            if (!login) {
                                OutlinedTextFieldApp(
                                    value = passwordConfirmation,
                                    onValueChange = { passwordConfirmation = it },
                                    placeholder = {
                                        Text(text = "подтвердите пароль", style = dataStyle)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    singleLine = true,
                                    textStyle = dataStyle,
                                    supportingText = {
                                        if (
                                            passwordConfirmation.isNotEmpty() &&
                                            passwordConfirmation != password
                                        ) {
                                            Text(text = "Пароли не совпадают", style = hintStyle)
                                        }
                                    },
                                    visualTransformation = if (passwordConfirmationVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        val image = if (passwordConfirmationVisible) {
                                            R.drawable.outline_visibility_24
                                        } else {
                                            R.drawable.outline_visibility_off_24
                                        }
                                        val description = if (passwordConfirmationVisible) {
                                            "Скрыть подтверждение пароля"
                                        } else {
                                            "Показать подтверждение пароля"
                                        }

                                        IconButton(
                                            onClick = {
                                                passwordConfirmationVisible =
                                                    !passwordConfirmationVisible
                                            }
                                        ) {
                                            Icon(
                                                painter = painterResource(id = image),
                                                contentDescription = description
                                            )
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                                )
                            } else {
                                val onCooldown = forgotCooldownSeconds > 0
                                TextButton(
                                    onClick = { viewModel.forgotRequest(email) },
                                    enabled = !onCooldown
                                ) {
                                    Text(
                                        text = if (onCooldown) "Повторить через $forgotCooldownSeconds с"
                                        else "Создать новый пароль",
                                        style = buttonTextStyle,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }


                            // Кнопка "Войти"
                            val text = if (login) "Войти" else "Зарегистрировать"
                            val credentialsValid =
                                email.isEmailValid() && password.length >= MIN_LENGTH_PASSWORD
                            val registrationValid =
                                credentialsValid &&
                                        passwordConfirmation == password &&
                                        passwordConfirmation.isNotEmpty() &&
                                        isAcceptedPersonalDataProcessingPolicy &&
                                        isLicenseAgreementAccepted
                            Button(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = paddingBetweenView),
                                onClick = {
                                    if (login) {
                                        viewModel.authWithEmail(email, password)
                                    } else {
                                        viewModel.registeredUserByEmail(email, password)
                                    }
                                },
                                enabled = if (login) credentialsValid else registrationValid,
                                shape = Shapes.medium,
                                elevation = ButtonDefaults.elevatedButtonElevation(
                                    defaultElevation = 1.dp
                                ),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                )
                            ) {
                                Text(
                                    text = text,
                                    style = buttonTextStyle
                                )
                            }


                            AnimatedVisibility(
                                visible = !login,
                                enter = slideInVertically(animationSpec = tween(durationMillis = 300))
                                        + fadeIn(animationSpec = tween(durationMillis = 300)),
                                exit = slideOutVertically(animationSpec = tween(durationMillis = 300))
                                        + fadeOut(animationSpec = tween(durationMillis = 300))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = paddingBetweenView * 3),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Start
                                    ) {
                                        Checkbox(
                                            checked = isLicenseAgreementAccepted,
                                            onCheckedChange = {
                                                isLicenseAgreementAccepted =
                                                    !isLicenseAgreementAccepted
                                            })
                                        val urlIntent = Intent(
                                            Intent.ACTION_VIEW,
                                            stringResource(id = R.string.url_to_license_agreement).toUri()
                                        )

                                        val text = "Я принимаю условия Лицензионного соглашения"
                                        val startIndex = 19
                                        val endIndex = text.length
                                        val annotationString = buildAnnotatedString {
                                            append(text)
                                            addStyle(
                                                style = SpanStyle(
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    textDecoration = TextDecoration.Underline
                                                ),
                                                start = startIndex, end = endIndex
                                            )
                                        }
                                        ClickableText(
                                            text = annotationString,
                                            style = hintStyle.copy(color = MaterialTheme.colorScheme.primary)
                                        ) {
                                            ctx.startActivity(urlIntent)
                                        }
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = paddingBetweenView),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Start
                                    ) {
                                        Checkbox(
                                            checked = isAcceptedPersonalDataProcessingPolicy,
                                            onCheckedChange = {
                                                isAcceptedPersonalDataProcessingPolicy =
                                                    !isAcceptedPersonalDataProcessingPolicy
                                            })
                                        val urlIntent = Intent(
                                            Intent.ACTION_VIEW,
                                            stringResource(id = R.string.url_to_personal_data_processing_policy).toUri()
                                        )

                                        val text =
                                            "Я ознакомлен с политикой обработки персональных данных"
                                        val startIndex = 15
                                        val endIndex = text.length
                                        val annotationString = buildAnnotatedString {
                                            append(text)
                                            addStyle(
                                                style = SpanStyle(
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    textDecoration = TextDecoration.Underline
                                                ),
                                                start = startIndex, end = endIndex
                                            )
                                        }
                                        ClickableText(
                                            text = annotationString,
                                            style = hintStyle.copy(color = MaterialTheme.colorScheme.primary)
                                        ) {
                                            ctx.startActivity(urlIntent)
                                        }
                                    }

                                }
                            }

                            // Вход через VK ID — альтернативный способ, он не
                            // относится к переключателю «Вход/Регистрация»,
                            // поэтому стоит под формой, за разделителем.
                            Spacer(modifier = Modifier.height(paddingBetweenView * 2))

                            Text(
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                text = "или",
                                style = styleHint
                            )

                            Spacer(modifier = Modifier.height(paddingBetweenView))

                            OneTap(
                                modifier = Modifier
                                    .fillMaxWidth(),
                                onAuth = { _, accessToken ->
                                    if (login) {
                                        viewModel.authWithVKID(
                                            vkid = accessToken.userID.toString(),
                                            vkAccessToken = accessToken.token,
                                            email = accessToken.userData.email ?: ""
                                        )
                                    } else {
                                        viewModel.registeredUserByVKID(
                                            vkid = accessToken.userID.toString(),
                                            vkAccessToken = accessToken.token,
                                            email = accessToken.userData.email ?: ""
                                        )
                                    }
                                },
                                onFail = { oneTapAuth, vkIdAuthFail ->
                                    Log.d("zzz", "onFail login $oneTapAuth ${vkIdAuthFail.description}")
                                    reportVkIdFail("login", vkIdAuthFail.description)
                                },
                                signInAnotherAccountButtonEnabled = true,
                            )

                            // Кнопка VK минует чекбоксы формы, поэтому согласие
                            // с документами оформлено текстом под ней.
                            val licenseUrl = stringResource(id = R.string.url_to_license_agreement)
                            val policyUrl =
                                stringResource(id = R.string.url_to_personal_data_processing_policy)
                            val vkLegalText =
                                "Если аккаунта ещё нет, он будет создан автоматически. " +
                                        "Продолжая, вы принимаете Лицензионное соглашение " +
                                        "и политику обработки персональных данных."
                            val licenseStart = vkLegalText.indexOf("Лицензионное")
                            val licenseEnd = licenseStart + "Лицензионное соглашение".length
                            val policyStart = vkLegalText.indexOf("политику")
                            val policyEnd = vkLegalText.length - 1
                            val vkLegalAnnotated = buildAnnotatedString {
                                append(vkLegalText)
                                val linkStyle = SpanStyle(
                                    color = MaterialTheme.colorScheme.tertiary,
                                    textDecoration = TextDecoration.Underline
                                )
                                addStyle(style = linkStyle, start = licenseStart, end = licenseEnd)
                                addStyle(style = linkStyle, start = policyStart, end = policyEnd)
                            }
                            ClickableText(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = paddingBetweenView),
                                text = vkLegalAnnotated,
                                style = hintStyle.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center
                                )
                            ) { offset ->
                                val url = when (offset) {
                                    in licenseStart until licenseEnd -> licenseUrl
                                    in policyStart until policyEnd -> policyUrl
                                    else -> null
                                }
                                url?.let { ctx.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) }
                            }
                        }
                    }
                }

                if (authUiState is AuthState.Loading) {
                    GenericLoading(
                        message = "Выполняется вход...",
                        onCloseClick = {
                            viewModel.loginJob?.cancel()
                            viewModel.resetAuthState()
                        }
                    )
                }
                if (registeredUiState is RegistrationState.Loading) {
                    GenericLoading(
                        message = "Регистрируем нового полььзователя...",
                        onCloseClick = {
                            viewModel.loginJob?.cancel()
                            viewModel.resetRegisteredState()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileDataRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    titleStyle: androidx.compose.ui.text.TextStyle,
    subtitleStyle: androidx.compose.ui.text.TextStyle,
    titleColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceBright),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(iconRes), null, modifier = Modifier.size(21.dp), tint = MaterialTheme.colorScheme.tertiary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = titleStyle, color = titleColor)
            Text(subtitle, style = subtitleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            painterResource(com.z_company.core.R.drawable.keyboard_arrow_right_24px),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProfileDataDivider() {
    androidx.compose.material3.HorizontalDivider(
        modifier = Modifier.padding(start = 70.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}
