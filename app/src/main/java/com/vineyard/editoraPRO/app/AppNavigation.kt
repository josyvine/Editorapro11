package com.vineyard.editoraPRO.app

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vineyard.editoraPRO.app.data.model.MainTab
import com.vineyard.editoraPRO.app.domain.export.BackgroundOptimizationHelper
import com.vineyard.editoraPRO.app.ui.StudioViewModel
import com.vineyard.editoraPRO.app.ui.components.AdMobBanner
import com.vineyard.editoraPRO.app.ui.components.BottomNavBar
import com.vineyard.editoraPRO.app.ui.components.SideNavRail
import com.vineyard.editoraPRO.app.ui.components.TopBar
import com.vineyard.editoraPRO.app.ui.screens.help.HelpScreen
import com.vineyard.editoraPRO.app.ui.screens.logic.AiLogicScreen
import com.vineyard.editoraPRO.app.ui.screens.settings.SettingsScreen
import com.vineyard.editoraPRO.app.ui.screens.studio.StudioScreen
import com.vineyard.editoraPRO.app.ui.theme.EditoraBg
import com.vineyard.editoraPRO.app.ui.theme.EditoraBorder
import com.vineyard.editoraPRO.app.ui.theme.EditoraSurface2
import com.vineyard.editoraPRO.app.ui.theme.EditoraTextPrimary
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppNavigation(
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
    adsInitialized: Boolean = false
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isBackInterceptorEnabled = state.activeTab != MainTab.STUDIO ||
        state.wizardStep > 1 ||
        state.isMaskEditActive ||
        state.isHelpGuideOpen ||
        state.isDownloadModelsOpen ||
        state.isQrGalleryOpen ||
        state.selectedQrEntry != null ||
        state.isQrScannerOpen ||
        state.pendingQrInstruction != null

    BackHandler(enabled = isBackInterceptorEnabled) {
        viewModel.handleBackPress()
    }

    LaunchedEffect(state.toastCounter) {
        if (state.toastMessage != null) {
            delay(2800L)
            viewModel.clearToast()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(EditoraBg)
    ) {
        val useRail = maxWidth >= 720.dp

        Scaffold(
            containerColor = EditoraBg,
            topBar = {
                TopBar(
                    apiProvider = state.apiProvider,
                    selectedModel = state.selectedModel,
                    keyCount = state.apiKeys.size
                )
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight()
                ) {
                    if (!useRail) {
                        BottomNavBar(
                            activeTab = state.activeTab,
                            onSelectTab = viewModel::setActiveTab
                        )
                    }
                    AdMobBanner(
                        adsInitialized = adsInitialized,
                        modifier = Modifier.navigationBarsPadding()
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
            ) {
                if (useRail) {
                    SideNavRail(
                        activeTab = state.activeTab,
                        onSelectTab = viewModel::setActiveTab,
                        modifier = Modifier.fillMaxHeight()
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val scrollState = rememberScrollState()
                    LaunchedEffect(
                        state.activeTab,
                        state.wizardStep,
                        state.step2SubStep,
                        state.settingsSubPage,
                        state.settingsModelsSubPage,
                        state.settingsPricingSubPage,
                        state.isHelpGuideOpen,
                        state.isDownloadModelsOpen
                    ) {
                        scrollState.scrollTo(0)
                    }

                    Column(
                        modifier = Modifier
                            .widthIn(max = 720.dp)
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        when (state.activeTab) {
                            MainTab.STUDIO -> StudioScreen(
                                state = state,
                                onSelectWizardStep = viewModel::setWizardStep,
                                onLoadReferenceVideo = viewModel::loadReferenceVideo,
                                onLoadYoutubeUrl = viewModel::loadYoutubeReference,
                                onAnalyzeReference = viewModel::analyzeReference,
                                onClearReference = { viewModel.clearReference(silent = false) },
                                onCancelStage1 = viewModel::cancelActiveProcess,
                                onAddUserClips = viewModel::addUserClips,
                                onRemoveUserClip = viewModel::removeUserClip,
                                onSortUserClipsByName = viewModel::sortUserClipsByName,
                                onMoveUserClip = viewModel::moveUserClip,
                                onLoadCustomAudio = viewModel::loadCustomAudio,
                                onClearCustomAudio = viewModel::clearCustomAudio,
                                onToggleIncludeAudio = viewModel::setIncludeAudioTrack,
                                onToggleAutoVisualQa = viewModel::setAutoVisualQa,
                                onExtraNotesChanged = viewModel::setExtraNotes,
                                onBuildEdit = viewModel::buildEdit,
                                onCancelStage2 = viewModel::cancelActiveProcess,
                                onBuildExternalPrompt = viewModel::buildExternalAiStudioPrompt,
                                onExternalScriptChanged = viewModel::setExternalScriptInput,
                                onRunExternalScript = viewModel::runImportedScript,
                                onShowToast = viewModel::showToast,
                                onSeek = viewModel::seekTo,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onQaFeedbackChanged = viewModel::setQaFeedbackInput,
                                onRunManualAutoFix = viewModel::runManualAutoFix,
                                onCancelStage3 = viewModel::cancelActiveProcess,
                                onExportVideo = viewModel::exportVideo,
                                onSaveToGallery = viewModel::saveExportedToGallery,
                                onNavigateToSettings = { viewModel.setActiveTab(MainTab.SETTINGS) },
                                onSelectStep2SubStep = viewModel::setStep2SubStep,
                                onToggleOptionsPromptExpanded = viewModel::toggleOptionsPromptExpanded,
                                onBuildPreviewProxy = viewModel::buildPreviewProxy,
                                onCancelPreviewProxy = viewModel::cancelPreviewProxyBuild,
                                onCancelExport = viewModel::cancelExport,
                                onToggleUseProxyPlayer = viewModel::setUseVideoProxyPlayer,
                                onExoPositionChanged = viewModel::onExoPositionChanged,
                                onExoPlayingChanged = viewModel::onExoPlayingChanged,
                                onToggleMaskEditMode = viewModel::toggleMaskEditMode,
                                onSetMaskPinMode = viewModel::setMaskPinMode,
                                onAddMaskPin = viewModel::addMaskCorrectionPin,
                                onUndoMaskPin = viewModel::undoLastMaskCorrectionPin,
                                onClearMaskPins = viewModel::clearAllMaskCorrectionPins,
                                onAnalyzeRefTracking = viewModel::analyzeReferenceTracking,
                                onAnalyzeClipsTracking = viewModel::analyzeUserClipsTracking,
                                onCancelTracking = viewModel::cancelTrackingAnalysis,
                                onToggleIncludeTracking = viewModel::setIncludeTrackingInPrompts,
                                onGetRefTrackingText = {
                                    viewModel.buildTrackingExportText(includeRef = true, includeUserClips = false)
                                },
                                onGetTrackingExportText = {
                                    viewModel.buildTrackingExportText(includeRef = true, includeUserClips = true)
                                },
                                onSelectOutputMode = viewModel::setOutputMode,
                                onExportImage = viewModel::exportImage,
                                onSaveImageToGallery = viewModel::saveExportedImageToGallery,
                                onExportVideoWithWatermark = viewModel::startVideoExport,
                                onExportImageWithWatermark = viewModel::startImageExport,
                                onWatchAdForCleanExports = viewModel::watchAdForCleanExports,
                                onPreloadRewardedAd = viewModel::preloadRewardedAd,
                                onOptimizeBackgroundExport = {
                                    (context as? Activity)?.let { act ->
                                        BackgroundOptimizationHelper.requestIgnoreBatteryOptimizations(act)
                                    }
                                },
                                onToggleQrGenerationEnabled = viewModel::toggleQrGenerationEnabled,
                                onOpenQrGallery = { viewModel.setQrGalleryOpen(true) },
                                onCloseQrGallery = { viewModel.setQrGalleryOpen(false) },
                                onSelectQrEntry = viewModel::selectQrEntry,
                                onDeleteQrEntry = viewModel::deleteQrEntry,
                                onDownloadQrToGallery = viewModel::downloadQrEntryToGallery,
                                onGetQrShareUri = viewModel::writeQrShareFileAndGetUri,
                                onOpenQrScanner = { viewModel.setQrScannerOpen(true) },
                                onCloseQrScanner = { viewModel.setQrScannerOpen(false) },
                                onQrScanned = viewModel::onQrRawPayloadScanned,
                                onImportQrFromImage = viewModel::importQrCodeFromImage,
                                onDismissQrInstruction = viewModel::dismissQrInstructionPopup
                            )
                            MainTab.AI_LOGIC -> AiLogicScreen(
                                state = state,
                                onBuildReportText = viewModel::buildFullReportText,
                                onWriteReportUri = viewModel::writeReportFileAndGetUri,
                                onClearExecutionLog = viewModel::clearExecutionLog,
                                onShowToast = viewModel::showToast,
                                onOpenPricingSettings = {
                                    viewModel.setSettingsSubPage(3)
                                    viewModel.setActiveTab(MainTab.SETTINGS)
                                },
                                onClearCrashReport = viewModel::clearCrashReport
                            )
                            MainTab.SETTINGS -> SettingsScreen(
                                state = state,
                                onSwitchProvider = viewModel::switchProvider,
                                onAddApiKey = viewModel::addApiKey,
                                onRemoveApiKey = viewModel::removeApiKey,
                                onFetchLiveModels = viewModel::fetchLiveModels,
                                onSelectModel = viewModel::selectModel,
                                onSelectThinkingLevel = viewModel::setThinkingLevel,
                                onSelectExportFps = viewModel::setExportFps,
                                onSelectMaxCanvasEdge = viewModel::setMaxCanvasEdge,
                                onSelectSettingsPage = viewModel::setSettingsSubPage,
                                onEnableApiKey = viewModel::enableApiKey,
                                onToggleEstimateCostInFreeTier = viewModel::setEstimateCostInFreeTier,
                                onSavePricingOverride = viewModel::saveModelPricingOverride,
                                onResetPricingOverride = viewModel::resetModelPricingOverride,
                                onClearEditUsage = viewModel::clearCurrentEditUsage,
                                onResetLifetimeUsage = viewModel::resetLifetimeUsage,
                                onImportCustomModel = viewModel::importCustomModel,
                                onRemoveCustomModel = viewModel::removeCustomModel,
                                onSelectSettingsModelsSubPage = viewModel::setSettingsModelsSubPage,
                                onSelectSettingsPricingSubPage = viewModel::setSettingsPricingSubPage,
                                onNavigateSettingsPrevious = viewModel::navigateSettingsPrevious,
                                onToggleApiKeysExpanded = viewModel::toggleApiKeysExpanded,
                                onUpdateCustomSlotProfile = viewModel::updateCustomSlotProfile,
                                onTestCustomModel = viewModel::testCustomModel
                            )
                            MainTab.HELP -> HelpScreen(
                                isSendingContact = state.isSendingContact,
                                contactSubmitSuccess = state.contactSubmitSuccess,
                                contactErrorMessage = state.contactErrorMessage,
                                onResetContactState = viewModel::resetContactState,
                                onSendContactMessage = viewModel::sendContactMessage,
                                isHelpGuideOpen = state.isHelpGuideOpen,
                                onSetHelpGuideOpen = viewModel::setHelpGuideOpen,
                                isDownloadModelsOpen = state.isDownloadModelsOpen,
                                onSetDownloadModelsOpen = viewModel::setDownloadModelsOpen
                            )
                        }
                    }
                }
            }
        }

        // Floating toast notification matching HTML toast banner
        AnimatedVisibility(
            visible = state.toastMessage != null,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it / 2 }),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 64.dp, start = 16.dp, end = 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = EditoraSurface2,
                border = BorderStroke(1.dp, EditoraBorder),
                shadowElevation = 10.dp,
                modifier = Modifier.testTag("toast_banner")
            ) {
                Text(
                    text = state.toastMessage.orEmpty(),
                    color = EditoraTextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}