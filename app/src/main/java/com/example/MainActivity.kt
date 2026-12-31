package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.auth.signOutUser
import com.example.data.isVerifiedAdmin
import com.example.data.ThemeMode
import com.example.notifications.EXTRA_TARGET_ARTICLE_ID
import com.example.notifications.sendTestNotification
import com.example.notifications.syncFcmTopics
import com.example.ui.components.HairlineRule
import com.example.ui.screens.AdminAiChatScreen
import com.example.ui.screens.AdminUsersScreen
import com.example.ui.screens.ArticleReaderScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.FavoritesScreen
import com.example.ui.screens.NewsFeedScreen
import com.example.ui.screens.NotificationSettingsScreen
import com.example.ui.components.AiPulseImageLoader
import com.example.ui.components.ImagePrefetchManager
import com.example.ui.theme.AiPulseIconViolet
import com.example.ui.theme.AiPulseMastheadViolet
import com.example.ui.theme.AiPulseTheme
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.viewmodel.AiPulseViewModel
import com.example.viewmodel.DataState
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

// No prominent Settings button — Settings/Notifications/Admin live inside the Gmail-style account circle menu!
enum class AppTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    READ("read", R.string.nav_news, Icons.Rounded.MenuBook, Icons.Rounded.MenuBook),
    SAVED("saved", R.string.nav_saved, Icons.Rounded.Bookmark, Icons.Outlined.BookmarkBorder),
    // Visible only to the admin (d0527102665@gmail.com); filtered out below
    // for every other user, and Firestore rules block the data regardless.
    AI("ai", R.string.nav_ai, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome),
}

enum class OverlayScreen {
    NONE,
    SETTINGS,
    ADMIN_USERS,
}

class MainActivity : ComponentActivity() {
    private var pendingArticleId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureImageLoader()
        pendingArticleId = intent?.getStringExtra(EXTRA_TARGET_ARTICLE_ID)

        setContent {
            val viewModel: AiPulseViewModel = viewModel()
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val textScale by viewModel.textScale.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val resolvedDark = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.AUTO -> systemDark
            }
            val currentDensity = LocalDensity.current

            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = currentDensity.fontScale * textScale.scale,
                ),
            ) {
                AiPulseTheme(darkTheme = resolvedDark) {
                    AiPulseRoot(
                        viewModel = viewModel,
                        resolvedDark = resolvedDark,
                        pendingArticleId = pendingArticleId,
                        onConsumePendingArticle = { pendingArticleId = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingArticleId = intent.getStringExtra(EXTRA_TARGET_ARTICLE_ID)
    }

    private fun configureImageLoader() {
        AiPulseImageLoader.ensure(applicationContext)
        ImagePrefetchManager.schedulePeriodic(applicationContext)
    }
}

@Composable
private fun AiPulseRoot(
    viewModel: AiPulseViewModel,
    resolvedDark: Boolean,
    pendingArticleId: String?,
    onConsumePendingArticle: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isSignedIn by remember { mutableStateOf(Firebase.auth.currentUser != null) }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(Firebase.auth.currentUser) }
    // Session can end outside the UI (revoked/expired/deleted account):
    // without this the app keeps showing signed-in/admin UI on a dead session.
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
            isSignedIn = auth.currentUser != null
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }
    // Sign-in is optional (guest mode reads everything); the Auth screen is
    // only shown when the reader explicitly asks for it.
    var showAuthScreen by remember { mutableStateOf(false) }
    var activeTab by rememberSaveable { mutableStateOf(AppTab.READ) }
    var overlayScreen by rememberSaveable { mutableStateOf(OverlayScreen.NONE) }
    var showPermissionDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val feedListState = rememberLazyListState()

    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val textScale by viewModel.textScale.collectAsStateWithLifecycle()
    val selectedInterests by viewModel.selectedInterests.collectAsStateWithLifecycle()
    val onboardingDone by viewModel.onboardingDone.collectAsStateWithLifecycle()
    val readingProgress by viewModel.readingProgress.collectAsStateWithLifecycle()
    val notificationSettings by viewModel.notificationSettings.collectAsStateWithLifecycle()
    val readerSettings by viewModel.readerSettings.collectAsStateWithLifecycle()
    val articlesState by viewModel.articlesState.collectAsStateWithLifecycle()
    val filteredArticles by viewModel.filteredArticles.collectAsStateWithLifecycle()
    val newSinceLastVisitArticles by viewModel.newSinceLastVisitArticles.collectAsStateWithLifecycle()
    val relatedArticles by viewModel.relatedArticles.collectAsStateWithLifecycle()
    val breakingHeadlines by viewModel.breakingHeadlines.collectAsStateWithLifecycle()
    val dailyBriefingArticles by viewModel.dailyBriefingArticles.collectAsStateWithLifecycle()
    val mostReadArticles by viewModel.mostReadArticles.collectAsStateWithLifecycle()
    val longReadArticles by viewModel.longReadArticles.collectAsStateWithLifecycle()
    val duplicateImageArticleIds by viewModel.duplicateImageArticleIds.collectAsStateWithLifecycle()
    val suppressedImageArticleIds by viewModel.suppressedImageArticleIds.collectAsStateWithLifecycle()
    val glossaryTerms by viewModel.glossaryTerms.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchFilterState by viewModel.searchFilterState.collectAsStateWithLifecycle()
    val availableSources by viewModel.availableSources.collectAsStateWithLifecycle()
    val searchSuggestions by viewModel.searchSuggestions.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val selectedArticle by viewModel.selectedArticle.collectAsStateWithLifecycle()
    val selectedArticleStartsFromTop by viewModel.selectedArticleStartsFromTop.collectAsStateWithLifecycle()
    val newsletterState by viewModel.newsletterState.collectAsStateWithLifecycle()
    val newsletterProfile by viewModel.newsletterProfile.collectAsStateWithLifecycle()
    val newsletterDraftTopics by viewModel.newsletterDraftTopics.collectAsStateWithLifecycle()
    val newsletterDraftDigest by viewModel.newsletterDraftDigest.collectAsStateWithLifecycle()
    val followPreferences by viewModel.followPreferences.collectAsStateWithLifecycle()
    val followedArticles by viewModel.followedArticles.collectAsStateWithLifecycle()
    val followedArticleIds by viewModel.followedArticleIds.collectAsStateWithLifecycle()
    val favoritesState by viewModel.favoritesState.collectAsStateWithLifecycle()
    val adminUsersState by viewModel.adminUsersState.collectAsStateWithLifecycle()
    val serverHealthState by viewModel.serverHealthState.collectAsStateWithLifecycle()
    val adminReportsState by viewModel.adminReportsState.collectAsStateWithLifecycle()
    val isSubmittingReport by viewModel.isSubmittingReport.collectAsStateWithLifecycle()
    val adminAiRequests by viewModel.adminAiRequests.collectAsStateWithLifecycle()
    val adminAiChats by viewModel.adminAiChats.collectAsStateWithLifecycle()
    val adminAiChatMessages by viewModel.adminAiChatMessages.collectAsStateWithLifecycle()
    val selectedAdminAiChatId by viewModel.selectedAdminAiChatId.collectAsStateWithLifecycle()
    val adminAiSubmissionError by viewModel.adminAiSubmissionError.collectAsStateWithLifecycle()
    val isSubmittingAdminAi by viewModel.isSubmittingAdminAi.collectAsStateWithLifecycle()
    val adminAiStreamState by viewModel.adminAiStreamState.collectAsStateWithLifecycle()
    val adminAiQueueOffer by viewModel.adminAiQueueOffer.collectAsStateWithLifecycle()
    val adminAiMemory by viewModel.adminAiMemory.collectAsStateWithLifecycle()
    val commentsState by viewModel.commentsState.collectAsStateWithLifecycle()
    val commentsCount by viewModel.commentsCount.collectAsStateWithLifecycle()
    val commentsHasMore by viewModel.commentsHasMore.collectAsStateWithLifecycle()
    val isLoadingMoreComments by viewModel.isLoadingMoreComments.collectAsStateWithLifecycle()
    val isPostingComment by viewModel.isPostingComment.collectAsStateWithLifecycle()
    val lastUpdatedLabel by viewModel.lastUpdatedLabel.collectAsStateWithLifecycle()
    val lastSyncedFullLabel by viewModel.lastSyncedFullLabel.collectAsStateWithLifecycle()
    val isOffline by viewModel.isOffline.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isLoadingMore by viewModel.isLoadingMore.collectAsStateWithLifecycle()
    val hasMoreArticles by viewModel.hasMoreArticles.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val notificationPermissionPromptNeeded by
        viewModel.notificationPermissionPromptNeeded.collectAsStateWithLifecycle()
    val lastHiddenArticleId by viewModel.lastHiddenArticleId.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isAdminUser = currentUser.isVerifiedAdmin()
    val visibleTabs = AppTab.entries.filter { it != AppTab.AI || isAdminUser }
    var restoredTab by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(readerSettings.openLastScreen, readerSettings.lastTabRoute) {
        if (!restoredTab && readerSettings.openLastScreen) {
            AppTab.entries.firstOrNull { it.route == readerSettings.lastTabRoute }?.let { activeTab = it }
        }
        restoredTab = true
    }
    LaunchedEffect(activeTab) { viewModel.setLastTabRoute(activeTab.route) }
    LaunchedEffect(isAdminUser, activeTab) {
        if (activeTab == AppTab.AI && !isAdminUser) activeTab = AppTab.READ
        if (!isAdminUser && overlayScreen == OverlayScreen.ADMIN_USERS) {
            overlayScreen = OverlayScreen.NONE
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            syncFcmTopics(
                newsEnabled = notificationSettings.newsTopicEnabled,
                wonderEnabled = notificationSettings.wonderTopicEnabled,
            )
            scope.launch { snackbarHostState.showSnackbar("ההתראות הופעלו.") }
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.reminder_permission_denied))
            }
        }
    }

    LaunchedEffect(isSignedIn) {
        if (isSignedIn) {
            showAuthScreen = false
            viewModel.attachUserSession()
        } else {
            // Guest mode (first launch or after sign-out): keep reading,
            // keep the current article/settings; only admin overlay closes.
            if (overlayScreen == OverlayScreen.ADMIN_USERS) {
                overlayScreen = OverlayScreen.NONE
            }
            viewModel.enterGuestMode()
        }
    }

    LaunchedEffect(notificationPermissionPromptNeeded) {
        if (notificationPermissionPromptNeeded) showPermissionDialog = true
    }

    LaunchedEffect(overlayScreen) {
        if (overlayScreen == OverlayScreen.SETTINGS) {
            viewModel.refreshNewsletterProfile()
        }
    }

    LaunchedEffect(pendingArticleId) {
        if (!pendingArticleId.isNullOrBlank()) {
            overlayScreen = OverlayScreen.NONE
            viewModel.openArticleById(pendingArticleId)
            onConsumePendingArticle()
        }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }

    // Undo snackbar after device-only article removal
    LaunchedEffect(lastHiddenArticleId) {
        if (lastHiddenArticleId == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "הכתבה הוסרה מהמכשיר בלבד.",
            actionLabel = "ביטול",
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoHideLastArticle()
        } else {
            viewModel.clearLastHiddenMarker()
        }
    }

    val doSignOut: () -> Unit = {
        signOutUser(credentialManager, scope) {
            isSignedIn = false
        }
    }

    if (showAuthScreen && !isSignedIn) {
        AuthScreen(
            onAuthSuccess = {
                isSignedIn = true
                showAuthScreen = false
            },
            onContinueAsGuest = { showAuthScreen = false },
        )
        return
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
    ) {
    when {
        selectedArticle != null -> {
            val article = selectedArticle!!
            // Related-article openings always start at the top; only a
            // regular feed/resume opening restores the saved position.
            val savedScroll = if (selectedArticleStartsFromTop) {
                0f
            } else {
                readingProgress.scrollFractionById[article.id] ?: 0f
            }
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = MaterialTheme.colorScheme.background,
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(innerPadding)
                ) {
                    ArticleReaderScreen(
                        article = article,
                        relatedArticles = relatedArticles,
                        readArticleIds = readingProgress.readArticleIds,
                        darkMode = resolvedDark,
                        isSaved = viewModel.isArticleSaved(article),
                        initialScrollFraction = savedScroll,
                        commentsState = commentsState,
                        commentsCount = commentsCount,
                        commentsHasMore = commentsHasMore,
                        isLoadingMoreComments = isLoadingMoreComments,
                        isPostingComment = isPostingComment,
                        isSubmittingReport = isSubmittingReport,
                        currentUserUid = currentUser?.uid,
                        isAdmin = isAdminUser,
                        adminAiRequests = adminAiRequests,
                        isSubmittingAdminAi = isSubmittingAdminAi,
                        onAskAdminAi = { question, contextArticle ->
                            viewModel.askAdminAi(question, contextArticle)
                        },
                        adminAiInstantConfigured = viewModel.adminAiInstantConfigured,
                        adminAiStreamState = adminAiStreamState,
                        adminAiQueueOffer = adminAiQueueOffer,
                        onConfirmAdminAiQueue = viewModel::confirmAdminAiQueueFallback,
                        onDismissAdminAiQueue = viewModel::dismissAdminAiQueueOffer,
                        onStopAdminAiStream = viewModel::stopAdminAiStream,
                        onConfirmAdminAction = viewModel::executeConfirmedAdminAction,
                        onOpenRelatedArticle = viewModel::openRelatedArticle,
                        onSubmitMistakeReport = { reason, details, onSubmitted ->
                            viewModel.submitArticleReport(article, reason, details, onSubmitted)
                        },
                        onPostComment = { text, onPosted -> viewModel.postComment(article.id, text, onPosted) },
                        onDeleteComment = { commentId -> viewModel.deleteComment(article.id, commentId) },
                        onReportComment = { comment -> viewModel.reportComment(article, comment) },
                        onToggleCommentHidden = { comment -> viewModel.toggleCommentHidden(article.id, comment) },
                        onToggleAuthorBlocked = { comment -> viewModel.blockCommentAuthor(comment) },
                        onLoadMoreComments = viewModel::loadMoreComments,
                        onRetryComments = viewModel::refreshComments,
                        onSaveScrollFraction = { articleId, frac ->
                            viewModel.saveScrollProgress(articleId, frac)
                        },
                        onSignInClick = { showAuthScreen = true },
                        textScaleLabel = textScale.labelHebrew,
                        onCycleTextScale = {
                            val all = com.example.data.TextScaleOption.entries
                            val next = all[(all.indexOf(textScale) + 1) % all.size]
                            viewModel.setTextScale(next)
                        },
                        onBack = { viewModel.closeArticle() },
                        onSave = { viewModel.saveArticle(article) },
                    )
                }
            }
        }

        overlayScreen == OverlayScreen.ADMIN_USERS && isAdminUser -> {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = MaterialTheme.colorScheme.background,
            ) { innerPadding ->
                Box(modifier = Modifier.padding(innerPadding)) {
                    AdminUsersScreen(
                        usersState = adminUsersState,
                        serverHealthState = serverHealthState,
                        reportsState = adminReportsState,
                        adminAiRequests = adminAiRequests,
                        adminAiChats = adminAiChats,
                        adminAiChatMessages = adminAiChatMessages,
                        selectedAdminAiChatId = selectedAdminAiChatId,
                        isSubmittingAdminAi = isSubmittingAdminAi,
                        adminAiSubmissionError = adminAiSubmissionError,
                        onAskAdminAi = { question, onSubmitted ->
                            viewModel.askAdminAi(question, null, onSubmitted)
                        },
                        onSelectAdminAiChat = viewModel::selectAdminAiChat,
                        onNewAdminAiChat = { viewModel.selectAdminAiChat(null) },
                        onDeleteAdminAiChat = viewModel::deleteAdminAiChat,
                        onRetryAdminAiMessage = viewModel::retryAdminAiMessage,
                        adminAiInstantConfigured = viewModel.adminAiInstantConfigured,
                        adminAiStreamState = adminAiStreamState,
                        adminAiQueueOffer = adminAiQueueOffer,
                        onConfirmAdminAiQueue = viewModel::confirmAdminAiQueueFallback,
                        onDismissAdminAiQueue = viewModel::dismissAdminAiQueueOffer,
                        onStopAdminAiStream = viewModel::stopAdminAiStream,
                        onConfirmAdminAction = viewModel::executeConfirmedAdminAction,
                        onUpdateReportStatus = viewModel::updateReportStatusForAdmin,
                        onDeleteReport = viewModel::deleteReportForAdmin,
                        onRefresh = viewModel::loadAdminUsers,
                        onBack = { overlayScreen = OverlayScreen.NONE },
                    )
                }
            }
        }

        overlayScreen == OverlayScreen.SETTINGS -> {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = MaterialTheme.colorScheme.background,
            ) { innerPadding ->
                Box(modifier = Modifier.padding(innerPadding)) {
                    NotificationSettingsScreen(
                        settings = notificationSettings,
                        themeMode = themeMode,
                        textScale = textScale,
                        selectedInterests = selectedInterests,
                        userEmail = currentUser?.email,
                        onSetThemeMode = viewModel::setThemeMode,
                        onSetTextScale = viewModel::setTextScale,
                        onToggleInterest = viewModel::toggleInterest,
                        onSetNewsTopic = viewModel::setNewsTopicEnabled,
                        onSetMorningDigest = viewModel::setMorningDigestEnabled,
                        onSetWonderTopic = viewModel::setWonderTopicEnabled,
                        onSetImportantOnly = viewModel::setImportantOnlyNotifications,
                        onPauseOneHour = viewModel::pauseNotificationsForOneHour,
                        onPauseUntilMorning = viewModel::pauseNotificationsUntilTomorrowMorning,
                        onTurnOffUntilReenabled = viewModel::turnOffNotificationsUntilReenabled,
                        onResumeNotifications = viewModel::resumeAllNotifications,
                        onSetDailyLimit = viewModel::setDailyLimit,
                        onSetQuietHoursEnabled = viewModel::setQuietHoursEnabled,
                        onSetQuietStart = viewModel::setQuietStartTime,
                        onSetQuietEnd = viewModel::setQuietEndTime,
                        onSetShabbatQuiet = viewModel::setShabbatQuietEnabled,
                        onSendTestNotification = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                val ok = sendTestNotification(context)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (ok) "נשלחה התראת ניסיון."
                                        else context.getString(R.string.reminder_permission_denied)
                                    )
                                }
                            }
                        },
                        onSignOut = doSignOut,
                        onBack = { overlayScreen = OverlayScreen.NONE },
                        newsletterState = newsletterState,
                        newsletterProfile = newsletterProfile,
                        newsletterDraftTopics = newsletterDraftTopics,
                        newsletterDraftDigest = newsletterDraftDigest,
                        onSubscribeNewsletter = { email, consent, topics, digest ->
                            viewModel.subscribeNewsletter(email, consent, topics, digest)
                        },
                        onResetNewsletterState = viewModel::resetNewsletterState,
                        onNewsletterDraftChange = viewModel::setNewsletterDraft,
                        onSaveNewsletterPreferences = viewModel::saveNewsletterPreferences,
                        onUnsubscribeNewsletter = viewModel::unsubscribeNewsletter,
                        onResubscribeNewsletter = viewModel::resubscribeNewsletter,
                        onResendNewsletterConfirmation =
                            viewModel::resendNewsletterConfirmation,
                        followPreferences = followPreferences,
                        onToggleFollowCompany = viewModel::toggleFollowCompany,
                        onAddFollowKeyword = viewModel::addFollowKeyword,
                        onRemoveFollowKeyword = viewModel::removeFollowKeyword,
                        onSetFollowOnlyNotifications =
                            viewModel::setFollowOnlyNotifications,
                        onSignIn = { showAuthScreen = true },
                        readerSettings = readerSettings,
                        onSetCardDensity = viewModel::setCardDensity,
                        onSetShowImages = viewModel::setShowImages,
                        onSetOpenLastScreen = viewModel::setOpenLastScreen,
                        onToggleHiddenCategory = viewModel::toggleHiddenCategory,
                        onSetBlockedWords = viewModel::setBlockedWords,
                        onSetImportantOnlyReading = viewModel::setImportantOnlyReading,
                        onSetPrefetchWifiOnly = viewModel::setPrefetchWifiOnly,
                        onSetDataSaver = viewModel::setDataSaver,
                        onClearCache = viewModel::clearAllDeviceArticles,
                        onResetPreferences = viewModel::resetReaderPreferences,
                        favoritesExportText = (favoritesState as? DataState.Success)?.data.orEmpty().joinToString("\n\n") { it.title + "\n" + it.sources.joinToString("\n") },
                    )
                }
            }
        }

        else -> {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 720.dp

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        if (!useRail) {
                            Column {
                                HairlineRule()
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 0.dp,
                                ) {
                                    visibleTabs.forEach { tab ->
                                        val selected = tab == activeTab
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { activeTab = tab },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = stringResource(tab.labelRes),
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = stringResource(tab.labelRes),
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = if (tab == AppTab.AI) AiPulseMastheadViolet else MaterialTheme.colorScheme.onBackground,
                                                selectedTextColor = if (tab == AppTab.AI) AiPulseMastheadViolet else MaterialTheme.colorScheme.onBackground,
                                                indicatorColor = if (tab == AppTab.AI) AiPulseIconViolet.copy(alpha = 0.18f) else Color.Transparent,
                                                unselectedIconColor = if (tab == AppTab.AI) AiPulseIconViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                                                unselectedTextColor = if (tab == AppTab.AI) AiPulseMastheadViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                                            ),
                                            modifier = Modifier.testTag("nav_tab_${tab.route}"),
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxHeight(),
                            ) {
                                Spacer(Modifier.width(12.dp))
                                visibleTabs.forEach { tab ->
                                    val selected = tab == activeTab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { activeTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes),
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(tab.labelRes),
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = if (tab == AppTab.AI) AiPulseMastheadViolet else MaterialTheme.colorScheme.onBackground,
                                            selectedTextColor = if (tab == AppTab.AI) AiPulseMastheadViolet else MaterialTheme.colorScheme.onBackground,
                                            indicatorColor = if (tab == AppTab.AI) AiPulseIconViolet.copy(alpha = 0.18f) else Color.Transparent,
                                            unselectedIconColor = if (tab == AppTab.AI) AiPulseIconViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = if (tab == AppTab.AI) AiPulseMastheadViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                        modifier = Modifier.testTag("rail_tab_${tab.route}"),
                                    )
                                }
                            }
                            VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            when (activeTab) {
                                AppTab.READ -> NewsFeedScreen(
                                    currentUser = currentUser,
                                    articlesState = articlesState,
                                    filteredArticles = filteredArticles,
                                    newSinceLastVisitArticles = newSinceLastVisitArticles,
                                    breakingHeadlines = breakingHeadlines,
                                    dailyBriefingArticles = dailyBriefingArticles,
                                    mostReadArticles = mostReadArticles,
                                    longReadArticles = longReadArticles,
                                    duplicateImageArticleIds = duplicateImageArticleIds,
                                    suppressedImageArticleIds = suppressedImageArticleIds,
                                    followedArticles = followedArticles,
                                    followedArticleIds = followedArticleIds,
                                    hasFollowPreferences = followPreferences.hasAny,
                                    glossaryTerms = glossaryTerms,
                                    selectedCategory = selectedCategory,
                                    searchQuery = searchQuery,
                                    searchFilterState = searchFilterState,
                                    availableSources = availableSources,
                                    searchSuggestions = searchSuggestions,
                                    recentSearches = recentSearches,
                                    selectedInterests = selectedInterests,
                                    onboardingDone = onboardingDone,
                                    readingProgress = readingProgress,
                                    lastUpdatedLabel = lastUpdatedLabel,
                                    lastSyncedFullLabel = lastSyncedFullLabel,
                                    isOffline = isOffline,
                                    isRefreshing = isRefreshing,
                                    isLoadingMore = isLoadingMore,
                                    hasMoreArticles = hasMoreArticles,
                                    darkMode = resolvedDark,
                                    isArticleSaved = { viewModel.isArticleSaved(it) },
                                    onSelectCategory = viewModel::selectCategory,
                                    onSearchQueryChange = viewModel::setSearchQuery,
                                    onSubmitSearch = viewModel::submitSearchQuery,
                                    onDateFilterChange = viewModel::setSearchDateFilter,
                                    onSourceFilterChange = viewModel::setSearchSourceFilter,
                                    onClearRecentSearches = viewModel::clearRecentSearches,
                                    onToggleInterest = viewModel::toggleInterest,
                                    onCompleteOnboarding = viewModel::completeInterestOnboarding,
                                    onArticleClick = viewModel::openArticle,
                                    onResumeArticle = viewModel::openArticleById,
                                    onSaveClick = viewModel::saveArticle,
                                    onHideArticle = { article -> viewModel.hideArticleFromDevice(article.id) },
                                    onRefresh = viewModel::refreshArticles,
                                    onLoadMore = viewModel::loadMoreArticles,
                                    onOpenSettings = { overlayScreen = OverlayScreen.SETTINGS },
                                    onOpenNotifications = { overlayScreen = OverlayScreen.SETTINGS },
                                    onClearDeviceCache = viewModel::clearAllDeviceArticles,
                                    onOpenAdminUsers = { overlayScreen = OverlayScreen.ADMIN_USERS },
                                    onSignOut = doSignOut,
                                    onSignIn = { showAuthScreen = true },
                                    listState = feedListState,
                                    readerSettings = readerSettings,
                                )
                                AppTab.SAVED -> FavoritesScreen(
                                    favoritesState = favoritesState,
                                    onDeleteFavorite = viewModel::deleteFavorite,
                                    onBack = { activeTab = AppTab.READ },
                                    isGuest = !isSignedIn,
                                )
                                AppTab.AI -> if (isAdminUser) {
                                    AdminAiChatScreen(
                                        adminAiRequests = adminAiRequests,
                                        adminAiChats = adminAiChats,
                                        adminAiChatMessages = adminAiChatMessages,
                                        selectedAdminAiChatId = selectedAdminAiChatId,
                                        adminAiMemory = adminAiMemory,
                                        isSubmittingAdminAi = isSubmittingAdminAi,
                                        adminAiSubmissionError = adminAiSubmissionError,
                                        onAskAdminAi = { question, onSubmitted ->
                                            viewModel.askAdminAi(question, null, onSubmitted)
                                        },
                                        onSelectAdminAiChat = viewModel::selectAdminAiChat,
                                        onNewAdminAiChat = { viewModel.selectAdminAiChat(null) },
                                        onDeleteAdminAiChat = viewModel::deleteAdminAiChat,
                                        onRetryAdminAiMessage = viewModel::retryAdminAiMessage,
                                        adminAiInstantConfigured = viewModel.adminAiInstantConfigured,
                                        adminAiStreamState = adminAiStreamState,
                                        adminAiQueueOffer = adminAiQueueOffer,
                                        onConfirmAdminAiQueue = viewModel::confirmAdminAiQueueFallback,
                                        onDismissAdminAiQueue = viewModel::dismissAdminAiQueueOffer,
                                        onStopAdminAiStream = viewModel::stopAdminAiStream,
                                        onConfirmAdminAction = viewModel::executeConfirmedAdminAction,
                                        onDeleteAdminAiMemory = viewModel::deleteAdminAiMemory,
                                    )
                                } else {
                                    // Regular users never see the AI tab; this is
                                    // only a safety net if state outlives sign-out.
                                    Box(modifier = Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (showPermissionDialog) {
        AlertDialog(
            onDismissRequest = {
                viewModel.markPermissionPromptShown()
                showPermissionDialog = false
            },
            shape = EditorialDialogCorner,
            title = { Text("התראות") },
            text = {
                Text(
                    "נשלח מבזק עובדתי בשורה אחת כשמתפרסמת ידיעה מרכזית או סיפור מדעי חשוב. ניתן להגביל כמות יומית ולהפעיל שקט בשבת בכל עת בהגדרות."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.markPermissionPromptShown()
                        showPermissionDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier.testTag("allow_notifications_dialog_button"),
                ) {
                    Text("אישור")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewModel.markPermissionPromptShown()
                        showPermissionDialog = false
                    }
                ) {
                    Text("לא עכשיו")
                }
            },
        )
    }
}
