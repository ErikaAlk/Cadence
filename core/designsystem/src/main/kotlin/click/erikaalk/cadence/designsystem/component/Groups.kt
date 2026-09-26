package click.erikaalk.cadence.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import click.erikaalk.coloroskit.components.CoBarAction
import click.erikaalk.coloroskit.components.CoBottomSheet
import click.erikaalk.coloroskit.components.CoCard
import click.erikaalk.coloroskit.components.CoCardPosition
import click.erikaalk.coloroskit.components.CoCategoryTitle
import click.erikaalk.coloroskit.components.CoListItem
import click.erikaalk.coloroskit.components.CoMenuItem
import click.erikaalk.coloroskit.components.CoPanelTitleBar
import click.erikaalk.coloroskit.components.CoPopupMenu
import click.erikaalk.coloroskit.components.CoTextField
import click.erikaalk.coloroskit.components.CoTrailing
import click.erikaalk.coloroskit.components.LocalCoBottomSheetClose
import click.erikaalk.coloroskit.tokens.CoTokens

/**
 * 一组拼成一张卡的行，首尾自动圆角（和库的 `CoCardGroup` 同一个规矩）。
 * 库的那个只收 `item` / `row`，这里每一行拿到自己的 [CoCardPosition]，想放什么放什么：
 * 菜单行、带步进器的行、按状态才出现的行。
 */
class CardGroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable (CoCardPosition) -> Unit>()

    fun row(content: @Composable (CoCardPosition) -> Unit) {
        rows += content
    }
}

/**
 * [title] 是卡片外的分组标题（`CoCategoryTitle`，12 Medium 次要色）：66% 的分组不写，只有组内容不自明时才写
 * （全局 DESIGN.md 第 9 章）。不写标题的组，上面留库的组间距 16。
 * [footer] 是卡片下方的页脚说明，只放一段话才说得清的东西。
 */
@Composable
fun CardGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    content: CardGroupScope.() -> Unit,
) {
    val rows = CardGroupScope().apply(content).rows
    if (rows.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        if (title != null) CoCategoryTitle(title) else Spacer(Modifier.height(CoTokens.List.groupTop))
        rows.forEachIndexed { i, row ->
            row(
                when {
                    rows.size == 1 -> CoCardPosition.Full
                    i == 0 -> CoCardPosition.Head
                    i == rows.lastIndex -> CoCardPosition.Tail
                    else -> CoCardPosition.Middle
                },
            )
        }
        footer?.let { CadenceFooter(it) }
    }
}

/**
 * 点开弹出菜单的一行（COUIMenuPreference）：右侧当前值 + 上下箭头，菜单从行尾弹出，选中项打勾。
 * 全局 DESIGN.md 第 10 章：下拉选择不写说明，只显示当前值。
 */
@Composable
fun MenuRow(title: String, position: CoCardPosition, value: String, items: List<CoMenuItem>) {
    var open by remember { mutableStateOf(false) }
    Box {
        CoListItem(title, position, trailing = CoTrailing.Menu(value), onClick = { open = true })
        // 锚点放在行尾的当前值上：锚在整行上的话，菜单右缘会对到屏幕边缘外
        Box(Modifier.align(Alignment.CenterEnd).padding(end = CoTokens.List.cardMarginH + CoTokens.List.paddingH)) {
            CoPopupMenu(open, { open = false }, items)
        }
    }
}

/**
 * 单个文本输入的面板：顶栏「取消 / 保存」（全局 DESIGN.md 11.2：文本输入用明确提交），
 * 校验失败写在输入框下面、配抖动（库的 `CoTextField`）。面板是独立窗口，页面上的提示会被它挡住。
 * [footer] 只写不写就会填错的那一句。
 */
@Composable
fun TextSheet(
    title: String,
    initial: String,
    label: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    footer: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    validate: (String) -> String? = { null },
) {
    var value by rememberSaveable { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    CoBottomSheet(onDismissRequest = onDismiss, grouped = true) {
        val close = LocalCoBottomSheetClose.current
        CoPanelTitleBar(
            title,
            dismiss = CoBarAction("取消", onClick = close, text = "取消"),
            confirm = CoBarAction("保存", text = "保存", onClick = {
                error = validate(value.trim())
                if (error == null) {
                    onSave(value.trim())
                    close()
                }
            }),
        )
        Column(Modifier.imePadding().padding(bottom = CoTokens.List.listBottomPadding)) {
            CoCard(contentPadding = PaddingValues(horizontal = CoTokens.List.paddingH)) {
                CoTextField(
                    value,
                    { value = it; error = null },
                    label = label,
                    error = error,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                )
            }
            footer?.let { CadenceFooter(it) }
        }
    }
}
