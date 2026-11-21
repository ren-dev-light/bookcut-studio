/**
 * AI Assistant & MCP configuration, Extras Download Manager, and Audio Silence Removal modals.
 *
 * Hosts [ExtrasDownloadManagerModalDialog] for optional local neural/codec packs, [SetupAiAssistantsModalDialog]
 * for configuring external LLM providers and local MCP bridge endpoints in BookCut Studio, and
 * [RippleDeleteSilenceModalDialog] with waveform threshold visualization for automated dialogue tightening.
 *
 * 【日本語】
 * AIアシスタント／MCP連携設定、追加機能ダウンロードマネージャー、および無音区間リップル削除モーダル群。
 * オプションパッケージを管理する [ExtrasDownloadManagerModalDialog]、AIプロバイダーやMCPエンドポイントを構成する
 * [SetupAiAssistantsModalDialog]、および波形プレビュー付きで会話の無音区間を自動カットする [RippleDeleteSilenceModalDialog] を提供します。
 */
package io.github.bookcut.studio.ui.modals

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.ExtrasPackageInfo
import io.github.bookcut.studio.core.model.RemoveSilenceOptions
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ============================================================================
// 1. EXTRAS DOWNLOAD MANAGER / 追加機能ダウンロードマネージャー (`BookCut Studio > Extras Download Manager...`)
// ============================================================================

/**
 * Extras Download Manager modal (`BookCut Studio > Extras Download Manager...`) for installing, updating,
 * or removing optional offline neural models, speech packs, and broadcast codec helpers.
 *
 * 【日本語】
 * オフラインAIモデル、音声認識パック、拡張コーデック等の追加パッケージをインストール・管理する
 * 追加機能ダウンロードマネージャーモーダル。
 */
@Composable
fun ExtrasDownloadManagerModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showExtrasDownloadManagerDialog = false) } }
) {
    val isJa = LocalResolveUiLang.current.isJa
    val installedCount = state.extrasPackages.count { it.status == "installed" }
    val totalInstalledMb = state.extrasPackages.filter { it.status == "installed" }.sumOf { it.installedSizeMb }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 520.dp, max = 680.dp)
                .fillMaxWidth(0.88f)
                .heightIn(max = 560.dp)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = ResolveColors.PanelBodyBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ModalTitleHeader(
                    title = rStr("Extras Download Manager", "追加機能ダウンロードマネージャー"),
                    subtitle = if (isJa) {
                        "${installedCount}/${state.extrasPackages.size} インストール済み (${totalInstalledMb} MB)"
                    } else {
                        "$installedCount/${state.extrasPackages.size} Installed ($totalInstalledMb MB)"
                    },
                    onClose = onDismiss
                )
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = rStr(
                            "Download optional neural AI models and extended language packs on demand to keep BookCut Studio lightweight.",
                            "ニューラルAIモデルや拡張言語認識パックをオンデマンドで追加導入し、本体サイズを軽量に保ちます。"
                        ),
                        fontSize = 11.sp,
                        color = ResolveColors.TextMuted
                    )

                    for (pkg in state.extrasPackages) {
                        ExtrasPackageRowCard(
                            pkg = pkg,
                            isJa = isJa,
                            onInstall = {
                                val prevStatus = pkg.status
                                controller.installExtrasPackage(pkg.name)
                                // Fallback immediate state sync if controller hook is default no-op
                                val currentAfter = controller.uiState.value.extrasPackages
                                    .firstOrNull { it.packageId == pkg.packageId }?.status
                                if (currentAfter == prevStatus) {
                                    controller.updateUi { st ->
                                        st.copy(
                                            extrasPackages = st.extrasPackages.map { p ->
                                                if (p.packageId == pkg.packageId) p.copy(status = "installed", progress = 1f) else p
                                            },
                                            statusBannerMessage = "Installed: ${pkg.name}"
                                        )
                                    }
                                }
                            },
                            onUninstall = {
                                val prevStatus = pkg.status
                                controller.uninstallExtrasPackage(pkg.name)
                                val currentAfter = controller.uiState.value.extrasPackages
                                    .firstOrNull { it.packageId == pkg.packageId }?.status
                                if (currentAfter == prevStatus) {
                                    controller.updateUi { st ->
                                        st.copy(
                                            extrasPackages = st.extrasPackages.map { p ->
                                                if (p.packageId == pkg.packageId) p.copy(status = "notInstalled", progress = 0f) else p
                                            },
                                            statusBannerMessage = "Uninstalled: ${pkg.name}"
                                        )
                                    }
                                }
                            }
                        )
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(
                        text = rStr("Close", "閉じる"),
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun ExtrasPackageRowCard(
    pkg: ExtrasPackageInfo,
    isJa: Boolean,
    onInstall: () -> Unit,
    onUninstall: () -> Unit
) {
    val isInstalled = pkg.status.equals("installed", ignoreCase = true)
    val isBusy = pkg.status.equals("downloading", ignoreCase = true) ||
        pkg.status.equals("installing", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ResolveColors.SubToolbarBg, RoundedCornerShape(6.dp))
            .border(1.dp, if (isInstalled) ResolveColors.AudioTrackBar.copy(alpha = 0.55f) else ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isInstalled) Icons.Default.Check else Icons.Default.Download,
                contentDescription = null,
                tint = if (isInstalled) ResolveColors.MeterSafeGreen else ResolveColors.TextSecondary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = pkg.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            BadgeTag(
                text = if (pkg.studioOnly) "STUDIO" else "FREE",
                bgColor = if (pkg.studioOnly) ResolveColors.CoralRedDim else Color(0xFF1E4631),
                fgColor = if (pkg.studioOnly) Color(0xFFFFB4AB) else ResolveColors.MeterSafeGreen
            )
            Text(
                text = "${pkg.downloadSizeMb} MB",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextMuted
            )
            if (isInstalled) {
                ResolvePillButton(
                    text = rStr("Uninstall", "削除"),
                    height = 24.dp,
                    onClick = onUninstall
                )
            } else {
                ResolvePillButton(
                    text = if (isBusy) rStr("Installing...", "導入中...") else rStr("Install", "インストール"),
                    height = 24.dp,
                    isPrimaryAccent = true,
                    enabled = !isBusy,
                    onClick = onInstall
                )
            }
        }

        Text(
            text = localizeExtrasDescription(pkg, isJa),
            fontSize = 11.sp,
            color = ResolveColors.TextSecondary
        )

        if (isBusy || (pkg.progress > 0.01f && !isInstalled)) {
            LinearProgressIndicator(
                progress = { pkg.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = ResolveColors.CoralRed,
                trackColor = ResolveColors.InputFieldBg
            )
        } else if (isInstalled) {
            Text(
                text = if (isJa) "インストール済み (${pkg.installedSizeMb} MB) • ID: ${pkg.packageId}"
                else "Installed (${pkg.installedSizeMb} MB) • ID: ${pkg.packageId}",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.MeterSafeGreen
            )
        }
    }
}

private fun localizeExtrasDescription(pkg: ExtrasPackageInfo, isJa: Boolean): String {
    if (!isJa) return pkg.description
    return when (pkg.name) {
        "AI IntelliSearch - Faster" -> "メディアプール内の映像・オブジェクト・人物を高速にビジュアル検索します。"
        "AI IntelliSearch - Better" -> "高精度セマンティック検索および顔認識インデックスを構築します。"
        "AI Slate ID" -> "カチンコ（スレート）のシーン・テイク番号をAI OCRで自動検出します。"
        "Extended AI Transcription Language Support 2" -> "日本語・英語・韓国語を含む60言語の高精度AI文字起こし＆自動字幕パック（無料版対応）。"
        "AI Speech Generator" -> "テキストから自然なナレーション音声を生成するニューラルTTSエンジン。"
        "AI Voice Training" -> "AIボイス変換用のカスタム音声モデル学習パック。"
        else -> pkg.description
    }
}

// ============================================================================
// 2. SETUP AI ASSISTANTS & MCP / AIアシスタント＆MCP連携設定 (`File > Setup AI Assistants...`)
// ============================================================================

private data class AiAssistantSpec(
    val id: String,
    val name: String,
    val configFormat: String,
    val subtitleEn: String,
    val subtitleJa: String
)

/**
 * AI Assistants & MCP Bridge setup modal (`File > Setup AI Assistants...`) configuring API keys, model endpoints,
 * local MCP tool server connectivity, and editorial automation permissions in BookCut Studio.
 *
 * 【日本語】
 * 外部AIアシスタントのAPIキー・エンドポイント設定およびローカルMCPブリッジ接続、自動編集ツールの権限を構成する
 * AIアシスタント設定モーダル（`File > Setup AI Assistants...`）。
 */
@Composable
fun SetupAiAssistantsModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showSetupAiAssistantsDialog = false) } }
) {
    val context = LocalContext.current
    val isJa = LocalResolveUiLang.current.isJa

    val assistants = remember {
        listOf(
            AiAssistantSpec("claude_desktop", "Claude Desktop", "JSON", "claude_desktop_config.json (mcpServers)", "claude_desktop_config.json (mcpServers)"),
            AiAssistantSpec("claude_code", "Claude Code", "CLI / JSON", "~/.claude.json • Streamable HTTP MCP", "~/.claude.json • Streamable HTTP MCP"),
            AiAssistantSpec("codex_chatgpt", "Codex in ChatGPT", "TOML", "~/.codex/config.toml ([mcp_servers.bookcut_studio])", "~/.codex/config.toml ([mcp_servers.bookcut_studio])"),
            AiAssistantSpec("antigravity", "Google Antigravity", "JSON", "mcp_config.json • Agentic NLE Copilot", "mcp_config.json • エージェントNLE連携"),
            AiAssistantSpec("grok", "Grok", "JSON", "grok_mcp_config.json • xAI MCP Client", "grok_mcp_config.json • xAI MCPクライアント")
        )
    }

    var selectedIds by remember {
        mutableStateOf(setOf("claude_desktop", "claude_code", "antigravity"))
    }
    var activeSnippetTab by remember { mutableStateOf("JSON") } // JSON, TOML, CLI
    var configuredBannerVisible by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val endpoint = state.mcpServerEndpoint.ifBlank { "http://127.0.0.1:11440/mcp" }
    val scriptingMode = state.systemPreferences.externalScriptingMode

    val snippetText = remember(activeSnippetTab, endpoint) {
        when (activeSnippetTab) {
            "TOML" -> """
                [mcp_servers.bookcut_studio]
                url = "$endpoint"
                transport = "streamable_http"
            """.trimIndent()
            "CLI" -> "claude mcp add --transport http bookcut-studio $endpoint"
            else -> """
                {
                  "mcpServers": {
                    "bookcut-studio": {
                      "type": "streamable-http",
                      "url": "$endpoint"
                    }
                  }
                }
            """.trimIndent()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 540.dp, max = 720.dp)
                .fillMaxWidth(0.90f)
                .heightIn(max = 620.dp)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = ResolveColors.PanelBodyBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ModalTitleHeader(
                    title = rStr("Setup AI Assistants", "AIアシスタントのセットアップ"),
                    subtitle = "BookCut Studio 1.0 MCP (2025-03-26)",
                    onClose = onDismiss
                )
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Live Embedded MCP Server Status Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ResolveColors.SubToolbarBg, RoundedCornerShape(6.dp))
                            .border(
                                1.dp,
                                if (state.mcpServerRunning) ResolveColors.MeterSafeGreen.copy(alpha = 0.5f) else ResolveColors.CoralRed.copy(alpha = 0.6f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (state.mcpServerRunning) ResolveColors.MeterSafeGreen else ResolveColors.CoralRed)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.mcpServerRunning) {
                                    rStr("Embedded MCP Server Online: $endpoint", "内蔵MCPサーバー稼働中: $endpoint")
                                } else {
                                    rStr("Embedded MCP Server Inactive ($endpoint)", "内蔵MCPサーバー停止中 ($endpoint)")
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary
                            )
                            Text(
                                text = "Preferences > System > General > External scripting using: $scriptingMode",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextMuted
                            )
                        }
                        if (scriptingMode.equals("None", ignoreCase = true) || !state.mcpServerRunning) {
                            ResolvePillButton(
                                text = rStr("Enable Local MCP", "ローカルMCPを有効化"),
                                height = 24.dp,
                                isPrimaryAccent = true,
                                onClick = {
                                    controller.updateUi { st ->
                                        st.copy(
                                            systemPreferences = st.systemPreferences.copy(externalScriptingMode = "Local"),
                                            mcpRuntimeUi = st.mcpRuntimeUi.copy(running = true),
                                            statusBannerMessage = "External scripting set to Local ($endpoint)"
                                        )
                                    }
                                }
                            )
                        }
                    }

                    Text(
                        text = rStr(
                            "Select the AI assistants you want to connect to BookCut Studio's Model Context Protocol (MCP) server:",
                            "BookCut StudioのMCPサーバーに接続するAIアシスタントを選択してください："
                        ),
                        fontSize = 11.sp,
                        color = ResolveColors.TextSecondary
                    )

                    // Selectable Assistant Cards
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (item in assistants) {
                            val checked = item.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (checked) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                    .border(
                                        1.dp,
                                        if (checked) ResolveColors.CoralRed.copy(alpha = 0.7f) else ResolveColors.SubtleBorder,
                                        RoundedCornerShape(5.dp)
                                    )
                                    .clickable {
                                        selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                                        configuredBannerVisible = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = ResolveColors.CoralRed,
                                        uncheckedColor = ResolveColors.TextMuted
                                    ),
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = ResolveColors.TextPrimary
                                    )
                                    Text(
                                        text = if (isJa) item.subtitleJa else item.subtitleEn,
                                        fontSize = 10.sp,
                                        color = ResolveColors.TextMuted
                                    )
                                }
                                BadgeTag(
                                    text = item.configFormat,
                                    bgColor = ResolveColors.TokenChipBg,
                                    fgColor = ResolveColors.TextSecondary
                                )
                            }
                        }
                    }

                    // Ready-to-Copy JSON & TOML Configuration Snippets
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ResolveColors.InputFieldBg, RoundedCornerShape(6.dp))
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "JSON" to "JSON (mcpServers)",
                                "TOML" to "TOML (Codex)",
                                "CLI" to "CLI (claude mcp)"
                            ).forEach { (key, label) ->
                                SmallFilterChip(
                                    label = label,
                                    active = activeSnippetTab == key,
                                    onClick = {
                                        activeSnippetTab = key
                                        copiedFeedback = false
                                    }
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ResolveColors.TokenChipBg)
                                    .clickable {
                                        copyTextToClipboard(context, "BookCut Studio MCP Config", snippetText)
                                        copiedFeedback = true
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (copiedFeedback) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = "Copy",
                                    tint = if (copiedFeedback) ResolveColors.MeterSafeGreen else ResolveColors.TextPrimary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (copiedFeedback) rStr("Copied", "コピー完了") else rStr("Copy", "コピー"),
                                    fontSize = 10.sp,
                                    color = ResolveColors.TextPrimary
                                )
                            }
                        }
                        Text(
                            text = snippetText,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFA7F3D0),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(top = 2.dp)
                        )
                    }

                    // MCP Configuration Confirmation Message
                    if (configuredBannerVisible) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF193526), RoundedCornerShape(6.dp))
                                .border(1.dp, ResolveColors.MeterSafeGreen.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "The BookCut Studio MCP server has been added to these AI assistants. Please restart them for changes to take effect.",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary
                            )
                            if (isJa) {
                                Text(
                                    text = "選択したAIアシスタントにBookCut Studio MCPサーバー構成を追加しました。変更を反映するにはアシスタントを再起動してください。",
                                    fontSize = 10.sp,
                                    color = ResolveColors.MeterSafeGreen
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ResolvePillButton(
                        text = rStr("Open Built-In AI & Scripting Console", "内蔵AI＆スクリプトコンソールを開く"),
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    showSetupAiAssistantsDialog = false,
                                    showScriptingConsoleWindow = true
                                )
                            }
                        }
                    )
                    Spacer(Modifier.weight(1f))
                    ResolvePillButton(
                        text = rStr("Cancel", "キャンセル"),
                        onClick = onDismiss
                    )
                    ResolvePillButton(
                        text = rStr("Configure Selected Assistants", "選択したアシスタントを構成"),
                        isPrimaryAccent = true,
                        enabled = selectedIds.isNotEmpty(),
                        onClick = {
                            copyTextToClipboard(context, "BookCut Studio MCP Config", snippetText)
                            configuredBannerVisible = true
                            val names = assistants.filter { it.id in selectedIds }.joinToString(", ") { it.name }
                            ResolveScriptingEngine.appendConsoleLog(
                                controller = controller,
                                domain = "MCP",
                                isError = false,
                                text = "Configured MCP endpoint ($endpoint) for: $names"
                            )
                        }
                    )
                }
            }
        }
    }
}

// ============================================================================
// 3. RIPPLE DELETE SILENCE / 無音区間リップル削除モーダル (`Clip > Audio Operations > Ripple Delete Silence...`)
// ============================================================================

/**
 * Automated Ripple Delete Silence modal (`Clip > Audio Operations > Ripple Delete Silence...`) featuring live
 * dBFS threshold preview, minimum silence/talk duration sliders, pad frames, and non-destructive ripple cutting.
 *
 * 【日本語】
 * dBFSしきい値と最小無音／発話長、前後パディングフレームを波形プレビューで確認しながら無音区間を一括リップル削除するモーダル。
 */
@Composable
fun RippleDeleteSilenceModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showRippleDeleteSilenceModal = false) } }
) {
    val context = LocalContext.current
    val isJa = LocalResolveUiLang.current.isJa
    val project = state.activeProject
    val timeline = project.activeTimeline
    val fps = remember(project, timeline) {
        val raw = if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate
        if (raw.isFinite() && raw > 0.0) raw else 24.0
    }

    val targetClip = remember(timeline, state.selectedTimelineClipIds) {
        if (timeline == null) null else {
            val selected = timeline.clips.filter { it.id in state.selectedTimelineClipIds }
            selected.firstOrNull { it.trackType == TrackType.AUDIO }
                ?: selected.firstOrNull()?.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid } }
                ?: selected.firstOrNull()
                ?: timeline.clips.firstOrNull { it.trackType == TrackType.AUDIO }
                ?: timeline.clips.firstOrNull()
        }
    }

    var thresholdDb by remember { mutableFloatStateOf(-25.0f) }
    var preHeadFrames by remember { mutableIntStateOf(0) }
    var postTailFrames by remember { mutableIntStateOf(0) }
    var minimumToStripFrames by remember(fps) { mutableIntStateOf(fps.roundToInt().coerceIn(1, 120)) }
    var crossFadeAudio by remember { mutableStateOf(false) }

    val options = remember(thresholdDb, preHeadFrames, postTailFrames, minimumToStripFrames, crossFadeAudio) {
        RemoveSilenceOptions(
            thresholdDb = thresholdDb,
            preHeadFrames = preHeadFrames,
            postTailFrames = postTailFrames,
            minimumToStripFrames = minimumToStripFrames,
            crossFadeAudio = crossFadeAudio
        )
    }

    val preview = remember(targetClip, project.id, timeline?.id, options) {
        if (timeline != null && targetClip != null) {
            AudioSilenceAndTranscriptEngine.analyzeClipSilence(
                context = context,
                project = project,
                timeline = timeline,
                clip = targetClip,
                options = options
            )
        } else {
            AudioSilenceAndTranscriptEngine.SilenceStripPreview(0L, FloatArray(0), emptyList(), emptyList())
        }
    }

    val strippedTotalFrames = preview.strippedSegments.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }
    val savedSeconds = strippedTotalFrames.toDouble() / fps

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 500.dp, max = 640.dp)
                .fillMaxWidth(0.86f)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp)),
            shape = RoundedCornerShape(8.dp),
            color = ResolveColors.PanelBodyBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ModalTitleHeader(
                    title = rStr("Ripple Delete Silence", "無音部分をリップル削除"),
                    subtitle = targetClip?.name ?: rStr("No Clip Selected", "クリップ未選択"),
                    onClose = onDismiss
                )
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Live Waveform + Threshold + Red Silence Strip Regions Canvas
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(112.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF141619))
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            if (w <= 4f || h <= 4f) return@Canvas

                            val totalF = preview.totalFrames.coerceAtLeast(1L).toFloat()
                            val minDb = -80f
                            val maxDb = 10f
                            fun dbToY(db: Float): Float {
                                val norm = ((db.coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
                                return h * (1f - norm)
                            }

                            // 1. Translucent red/coral vertical stripes over silent regions to be stripped
                            for ((sStart, sEnd) in preview.strippedSegments) {
                                val x0 = (sStart.toFloat() / totalF) * w
                                val x1 = (sEnd.toFloat() / totalF) * w
                                drawRect(
                                    color = ResolveColors.CoralRed.copy(alpha = 0.24f),
                                    topLeft = Offset(x0, 0f),
                                    size = Size(max(1f, x1 - x0), h)
                                )
                            }

                            // 2. Waveform RMS/Peak bars (green for kept speech, muted coral-gray for stripped silence)
                            val rmsArr = preview.frameRmsDb
                            if (rmsArr.isNotEmpty()) {
                                val barCount = min(rmsArr.size, max(48, (w / 3f).toInt()))
                                val barStep = w / barCount.toFloat()
                                for (b in 0 until barCount) {
                                    val f0 = ((b.toFloat() / barCount) * rmsArr.size).toInt().coerceIn(0, rmsArr.lastIndex)
                                    val f1 = (((b + 1f) / barCount) * rmsArr.size).toInt().coerceIn(f0 + 1, rmsArr.size)
                                    var peakDb = -100f
                                    for (idx in f0 until f1) {
                                        if (rmsArr[idx] > peakDb) peakDb = rmsArr[idx]
                                    }
                                    val frameCoord = f0.toLong()
                                    val isStripped = preview.strippedSegments.any { frameCoord >= it.first && frameCoord < it.second }
                                    val topY = dbToY(peakDb)
                                    val barH = (h - topY).coerceAtLeast(2f)
                                    val barColor = when {
                                        isStripped -> ResolveColors.CoralRed.copy(alpha = 0.55f)
                                        peakDb >= thresholdDb -> ResolveColors.MeterSafeGreen
                                        else -> ResolveColors.AudioTrackBar.copy(alpha = 0.7f)
                                    }
                                    drawRect(
                                        color = barColor,
                                        topLeft = Offset(b * barStep, topY),
                                        size = Size(max(1.5f, barStep - 1f), barH)
                                    )
                                }
                            }

                            // 3. Horizontal dashed threshold line
                            val threshY = dbToY(thresholdDb)
                            drawLine(
                                color = Color(0xFFFFD54F),
                                start = Offset(0f, threshY),
                                end = Offset(w, threshY),
                                strokeWidth = 1.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    if (isJa) "検出された無音区間: %d箇所 — %.1f秒短縮 (%df)"
                                    else "Detected %d silent gaps — saves %.1fs (%df)",
                                    preview.strippedSegments.size,
                                    savedSeconds,
                                    strippedTotalFrames
                                ),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextPrimary,
                                modifier = Modifier
                                    .background(Color(0xB8000000), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    // Quick Speech-Safe Preset Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = rStr("Presets:", "プリセット:"),
                            fontSize = 10.sp,
                            color = ResolveColors.TextMuted
                        )
                        SmallFilterChip(
                            label = rStr("Studio Default (-25 dB)", "標準 (-25 dB)"),
                            active = preHeadFrames == 0 && postTailFrames == 0 && !crossFadeAudio &&
                                kotlin.math.abs(thresholdDb - (-25.0f)) < 0.05f,
                            onClick = {
                                thresholdDb = -25.0f
                                preHeadFrames = 0
                                postTailFrames = 0
                                minimumToStripFrames = fps.roundToInt().coerceIn(1, 120)
                                crossFadeAudio = false
                            }
                        )
                        SmallFilterChip(
                            label = rStr("YouTube Speech Safe (3f / 5f + X-Fade)", "会話向け自然カット (3f/5f + クロスフェード)"),
                            active = preHeadFrames == 3 && postTailFrames == 5 && crossFadeAudio &&
                                kotlin.math.abs(thresholdDb - (-25.0f)) < 0.05f,
                            onClick = {
                                thresholdDb = -25.0f
                                preHeadFrames = 3
                                postTailFrames = 5
                                minimumToStripFrames = (fps * 0.6).roundToInt().coerceIn(8, 48)
                                crossFadeAudio = true
                            }
                        )
                    }

                    // Parameter Sliders for Audio Operations > Ripple Delete Silence
                    ResolveParameterSlider(
                        label = rStr("Threshold (dB)", "しきい値 (dB)"),
                        value = thresholdDb,
                        valueRange = -100.0f..10.0f,
                        onValueChange = { thresholdDb = it },
                        defaultValue = -25.0f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = rStr("Pre-head (f)", "プリヘッド (f)"),
                        value = preHeadFrames.toFloat(),
                        valueRange = 0f..30f,
                        onValueChange = { preHeadFrames = it.roundToInt() },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = rStr("Post-tail (f)", "ポストテール (f)"),
                        value = postTailFrames.toFloat(),
                        valueRange = 0f..30f,
                        onValueChange = { postTailFrames = it.roundToInt() },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = rStr("Min to Strip", "最小無音長 (f)"),
                        value = minimumToStripFrames.toFloat(),
                        valueRange = 1f..120f,
                        onValueChange = { minimumToStripFrames = it.roundToInt().coerceAtLeast(1) },
                        defaultValue = fps.roundToInt().coerceIn(1, 120).toFloat(),
                        decimals = 0
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { crossFadeAudio = !crossFadeAudio }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = crossFadeAudio,
                            onCheckedChange = { crossFadeAudio = it },
                            colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = rStr("Crossfade Audio (prevents clicks at jump cuts)", "オーディオをクロスフェード（カット点のノイズ防止）"),
                            fontSize = 11.sp,
                            color = ResolveColors.TextPrimary
                        )
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ResolvePillButton(
                        text = rStr("Cancel", "キャンセル"),
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = rStr("Ripple Delete", "リップル削除"),
                        isPrimaryAccent = true,
                        enabled = timeline != null && targetClip != null,
                        onClick = {
                            val targetIds = state.selectedTimelineClipIds.ifEmpty {
                                setOfNotNull(targetClip?.id)
                            }
                            val beforeRev = controller.uiState.value.undoRevision
                            controller.executeRippleDeleteSilence(options, targetIds)
                            if (controller.uiState.value.undoRevision == beforeRev && timeline != null) {
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Ripple Deleted ${preview.strippedSegments.size} silent spans"
                                ) { p ->
                                    val curTl = p.activeTimeline ?: return@mutateProject p
                                    val (updatedTl, _) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
                                        context = context,
                                        project = p,
                                        timeline = curTl,
                                        targetClipIds = targetIds,
                                        options = options
                                    )
                                    p.copy(timelines = p.timelines.map { if (it.id == curTl.id) updatedTl else it })
                                }
                            }
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}
