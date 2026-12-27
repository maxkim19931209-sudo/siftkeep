package com.bx.xiutanmu.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.AiLocale
import com.bx.xiutanmu.core.storage.DetectedSource
import com.bx.xiutanmu.core.storage.FolderStrategy
import com.bx.xiutanmu.core.storage.SmartFolderEngine
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.launch

/** 首次导入时的温和 SAF 根目录授权引导（仅使用系统 ACTION_OPEN_DOCUMENT_TREE，绝不申请全局存储权限） */
@Composable
fun SafFolderGuideSheet(
    onChooseFolder: () -> Unit,
    onSkipUseDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    XiuBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.sf_guide_title),
    ) {
        Text(
            text = stringResource(R.string.sf_guide_desc),
            color = p.inkSecondary,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.sf_guide_safe_note),
            color = p.inkMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PillButton(
                text = stringResource(R.string.sf_guide_skip),
                modifier = Modifier.weight(1f),
                onClick = onSkipUseDefault,
            )
            PillButton(
                text = stringResource(R.string.sf_guide_choose),
                filled = true,
                modifier = Modifier.weight(1.2f),
                onClick = onChooseFolder,
            )
        }
    }
}

/** 首次遇到新来源时的「轻问一次」底部卡片（① 单建来源文件夹 / ② 按内容主题 / ③ 先放收件箱） */
@Composable
fun SmartFolderAskSourceSheet(
    source: DetectedSource,
    remainingCount: Int,
    onSelect: (FolderStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val isEn = AiLocale.isEnglish()
    val sourceName = source.displayLabel(isEn)
    val previewSourceFolder = SmartFolderEngine.buildInitialTargetSubfolder(source, FolderStrategy.SOURCE_FOLDER, isEn)
    val previewTopicFolder = SmartFolderEngine.buildInitialTargetSubfolder(source, FolderStrategy.TOPIC_FOLDER, isEn)
    val previewInboxFolder = SmartFolderEngine.buildInitialTargetSubfolder(source, FolderStrategy.INBOX, isEn)

    XiuBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.sf_ask_title, sourceName),
    ) {
        Text(
            text = stringResource(R.string.sf_ask_desc, sourceName),
            color = p.inkSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        if (remainingCount > 1) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.sf_ask_remaining, remainingCount),
                color = p.inkMuted,
                fontSize = 11.5.sp,
            )
        }
        Spacer(Modifier.height(12.dp))

        SmartFolderChoiceCard(
            title = stringResource(R.string.sf_opt_source_title, sourceName),
            subtitle = stringResource(R.string.sf_opt_path_preview, previewSourceFolder),
            onClick = { onSelect(FolderStrategy.SOURCE_FOLDER) },
        )
        Spacer(Modifier.height(8.dp))
        SmartFolderChoiceCard(
            title = stringResource(R.string.sf_opt_topic_title),
            subtitle = stringResource(R.string.sf_opt_topic_preview, previewTopicFolder),
            onClick = { onSelect(FolderStrategy.TOPIC_FOLDER) },
        )
        Spacer(Modifier.height(8.dp))
        SmartFolderChoiceCard(
            title = stringResource(R.string.sf_opt_inbox_title),
            subtitle = stringResource(R.string.sf_opt_path_preview, previewInboxFolder),
            onClick = { onSelect(FolderStrategy.INBOX) },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.sf_ask_footer),
            color = p.inkMuted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun SmartFolderChoiceCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.surfaceMuted)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .let { mod ->
                mod
            },
    ) {
        SheetAction(text = title, onClick = onClick)
        Text(
            text = subtitle,
            color = p.inkMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp, bottom = 2.dp),
        )
    }
}

/** 设置页「智能文件夹与规则」管理弹层：规则透明可见、可修改策略、可单条删除，含「存入后删除原文件」开关 */
@Composable
fun SmartFolderRulesSheet(
    container: AppContainer,
    customStorageLabel: String,
    onPickStorageDir: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEn = AiLocale.isEnglish()
    val rules by container.smartFolders.rules.collectAsStateWithLifecycle(initialValue = emptyList())
    val deleteSource by container.settings.deleteSourceAfterImport.collectAsStateWithLifecycle(initialValue = false)

    XiuBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.sf_rules_title),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // SAF 根目录状态行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.surfaceMuted)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sf_rules_root_label), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (customStorageLabel.isBlank()) stringResource(R.string.sf_rules_root_unset) else customStorageLabel,
                        color = p.inkSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PillButton(stringResource(R.string.setting_storage_change)) { onPickStorageDir() }
            }

            // 存入后删除原文件开关（默认关闭）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.surfaceMuted)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sf_delete_src_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        stringResource(R.string.sf_delete_src_desc),
                        color = p.inkSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                XiuSwitch(
                    checked = deleteSource,
                    onCheckedChange = { on ->
                        scope.launch { container.settings.setDeleteSourceAfterImport(on) }
                    },
                )
            }

            Text(
                text = stringResource(R.string.sf_rules_list_header, rules.size),
                color = p.inkSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )

            if (rules.isEmpty()) {
                Text(
                    text = stringResource(R.string.sf_rules_empty),
                    color = p.inkMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                rules.forEach { rule ->
                    val currentStrategy = FolderStrategy.fromCode(rule.strategy)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.surfaceMuted)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = rule.sourceLabel.ifBlank { SmartFolderEngine.knownSourceLabel(rule.sourceKey, isEn) },
                                    color = p.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(R.string.sf_rule_folder_line, rule.targetSubfolder),
                                    color = p.inkSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PillButton(stringResource(R.string.sf_rule_delete), textOnly = true) {
                                scope.launch {
                                    container.smartFolders.deleteRule(rule.sourceKey)
                                    context.toast(context.getString(R.string.sf_rule_deleted_toast))
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PillButton(
                                text = stringResource(R.string.sf_strategy_source_short),
                                filled = currentStrategy == FolderStrategy.SOURCE_FOLDER,
                                modifier = Modifier.weight(1f),
                            ) {
                                scope.launch {
                                    container.smartFolders.updateRuleStrategy(rule, FolderStrategy.SOURCE_FOLDER, isEn)
                                }
                            }
                            PillButton(
                                text = stringResource(R.string.sf_strategy_topic_short),
                                filled = currentStrategy == FolderStrategy.TOPIC_FOLDER,
                                modifier = Modifier.weight(1f),
                            ) {
                                scope.launch {
                                    container.smartFolders.updateRuleStrategy(rule, FolderStrategy.TOPIC_FOLDER, isEn)
                                }
                            }
                            PillButton(
                                text = stringResource(R.string.sf_strategy_inbox_short),
                                filled = currentStrategy == FolderStrategy.INBOX,
                                modifier = Modifier.weight(1f),
                            ) {
                                scope.launch {
                                    container.smartFolders.updateRuleStrategy(rule, FolderStrategy.INBOX, isEn)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
