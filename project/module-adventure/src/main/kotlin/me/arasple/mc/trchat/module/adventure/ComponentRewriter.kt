package me.arasple.mc.trchat.module.adventure

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.Style

/**
 * 逐节点重写组件树：只替换「文本内容」，保留原组件自己声明的样式。
 *
 * 这是 TrChat 与 CraftEngine 等组件型聊天插件共存的基础（#483、#511）：
 *
 * 1. 只有带文本的 [TextComponent] 才会交给 [transform]，其余节点（translatable、object 等）原样保留；
 * 2. 原组件声明的样式优先，[transform] 产出的样式只用来补缺省值
 *    —— 这样自定义字体（font）、表情自身的颜色、hover 不会被 TrChat 的频道格式覆盖；
 * 3. 样式按 Adventure 的继承规则向下传递：祖先声明过的属性视为「已声明」，
 *    通过 [transform] 的第二个参数告知调用方，由调用方决定哪些默认值不该再写。
 *
 * 相比旧的「递归整棵树 + 事后暴力刷色/刷 hover」，这里不做任何二次覆盖：
 * 每个节点只被处理一次，优先级完全由 [Style.merge] 表达。
 */
object ComponentRewriter {

    /**
     * @param transform (节点文本, 原组件树已声明的样式) -> 重写后的组件
     */
    fun rewrite(root: Component, transform: (String, Style) -> Component): Component {
        return rewrite(root, Style.empty(), transform)
    }

    private fun rewrite(
        node: Component,
        inherited: Style,
        transform: (String, Style) -> Component
    ): Component {
        // 原组件树到当前节点为止声明过的样式，决定后续节点还要不要补默认值。
        val declared = inherited.merge(node.style())
        val children = node.children().map { rewrite(it, declared, transform) }
        if (node !is TextComponent || node.content().isEmpty()) {
            return node.children(children)
        }
        val formatted = transform(node.content(), declared)
        return formatted
            // 文本管线自己的子节点（函数、变量输出）属于这段文本，排在原组件子节点之前。
            .children(formatted.children() + children)
            // Style.merge 的入参优先：原组件的 color / font / hover / click 覆盖 TrChat 的结果。
            .style(formatted.style().merge(node.style()))
    }
}
