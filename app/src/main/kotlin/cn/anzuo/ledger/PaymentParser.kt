package cn.anzuo.ledger

import cn.anzuo.ledger.Expense.Source
import cn.anzuo.ledger.Expense.Source.ALIPAY
import cn.anzuo.ledger.Expense.Source.WECHAT
import java.text.Normalizer
import java.util.regex.Pattern

internal object PaymentParser {
    private const val WECHAT_PACKAGE = "com.tencent.mm"
    private const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

    private const val NUMBER = "(" + Money.DECIMAL + ")(?![0-9万千]|[.,][0-9])"
    private const val CURRENCY = "(?:¥|人民币|CNY)"
    private const val SHOP_LABEL = "商户(?:全称|简称|名称|名)?|商家(?:名称)?|收款(?:商户|商家|方)|交易(?:对方|门店)" +
            "|(?:支付|付款|消费)对象|消费商户|付款给|门店(?:名称)?"
    private const val DEBIT = "(?:自动)?扣[款费]"
    private const val DEBIT_BOUNDARY = "(?=$|[\\s:!,。¥0-9]|人民币|CNY)"
    private const val DEBIT_DONE = "(?:你|您)?已(?:成功)?" + DEBIT
    private const val CONFIRMED = "(?:(?:支付|付款|消费|交易|" + DEBIT + ")(?:成功|完成)|已成功(?:支付|付款)" +
            "|(?m:^[ \\t]*(?:微信支付[ \\t]*:?[ \\t]*)?" + DEBIT_DONE + DEBIT_BOUNDARY + "))"
    private const val PAID_LABEL = "实付(?:款)?金额|实付|实际支付|实际付款"
    private const val AMOUNT_LABEL = "(?:支付|付款|消费|支出|交易|" + DEBIT + ")金额|金额"
    private const val DETAIL_LABEL = "(?:支付|付款|交易|" + DEBIT + ")时间|支付方式|付款方式|优惠" +
            "|订单号|(?:微信支付|支付|交易)单号|(?:支付宝)?交易号"
    private const val FIELD_LABEL = PAID_LABEL + "|" + AMOUNT_LABEL + "|" + SHOP_LABEL + "|" + DETAIL_LABEL
    private val OUTGOING = Pattern.compile(CONFIRMED + "|支付凭证|付款凭证" +
            "|(?:你|您)(?:已)?(?:支付|付款|消费)了")
    private val EXCLUDED = Pattern.compile("(?:退款|退回)(?:已)?(?:成功|到账|通知|提醒|失败|处理中|凭证)" +
            "|(?:已|正在|申请|部分|全额)(?:退款|退回)|(?m:^[ \\t]*(?:退款|退回)(?:金额)?(?=[ \\t:¥]|$))" +
            "|(?:支付|付款|交易|" + DEBIT + ")(?:失败|取消|关闭)|(?:未|待)" + DEBIT +
            "|(?m:^[ \\t]*(?:即)?将" + DEBIT + ")" +
            "|未(?:支付|付款)|待(?:支付|付款)|请(?:支付|付款)|付款请求|收款成功|收款到账|到账通知" +
            "|收到.{0,16}(?:付款|转账|红包)|验证码|还款成功|充值成功")
    private val PAYMENT_TITLE = Pattern.compile(
        "^(?:支付|付款)(?:成功|完成|凭证)(?:通知|提醒)?(?:$|[\\s:!,。])")
    private val WECHAT_TITLE = Pattern.compile(
        "^微信支付(?:凭证|通知|提醒|成功|完成|账单)?(?:$|[\\s:!,。(·-])")
    private val WECHAT_DEBIT_TITLE = Pattern.compile(
        "^(?:微信支付[ \\t]*:?[ \\t]*)?(?:" + DEBIT_DONE + "|" + DEBIT +
            "(?:成功|完成|通知|提醒))(?:通知|提醒)?" + DEBIT_BOUNDARY)
    private val WECHAT_OVERVIEW = Pattern.compile(
        "(?:微信(?:通知)?|WeChat)?(?:\\s*\\([0-9]+条新消息\\))?", Pattern.CASE_INSENSITIVE)
    private val WECHAT_SENDER = Pattern.compile(
        "^(?:\\[[0-9]+条\\][ \\t]*)?(?:微信支付[ \\t]*:|\\[微信支付\\]|【微信支付】)")
    private val WECHAT_RECEIPT_HEADING = Pattern.compile(
        "^(?:(?:微信支付(?:[ \\t]*:|\\R)|\\[微信支付\\]|【微信支付】)\\s*)?微信支付凭证(?=$|[\\s:!,。¥])")
    private val WECHAT_RECEIPT_DETAIL = Pattern.compile(
        "(?:使用[^\\r\\n]{1,120}?(?:付款|支付)|(?:查看)?交易详情)(?=$|[\\s:;,。!]|" + CURRENCY + ")")
    private val WECHAT_RECEIPT_AMOUNT = Pattern.compile(
        "(?<![+\\-])" + CURRENCY + "[ \\t]*" + NUMBER + "(?=$|[\\s.,;。!]|元|(?:查看)?交易详情)")
    private val REAL_AMOUNT = Pattern.compile(
        "(?:" + PAID_LABEL + ")[ \\t]*[: ]?[ \\t]*" + CURRENCY + "?[ \\t]*" + NUMBER)
    private val LABELED_AMOUNT = Pattern.compile(
        "(?<![\\p{L}\\p{N}])(?:" + AMOUNT_LABEL + ")[ \\t]*[: ]?[ \\t]*" + CURRENCY + "?[ \\t]*" + NUMBER)
    private val PAID_IN_SENTENCE = Pattern.compile(
        "(?m)(?:" + CONFIRMED + "|(?:支付|付款|消费)了)[ \\t]*[: ]?[ \\t]*" +
            CURRENCY + "?[ \\t]*" + NUMBER + "(?=[ \\t]*(?:元|[。!,;]|$))")
    private val DISPLAYED_AMOUNT = Pattern.compile(
        "(?m)^[ \\t]*" + CURRENCY + "[ \\t]*" + NUMBER + "[ \\t]*(?:元)?[ \\t]*$")
    private val WECHAT_SHORT_PAYMENT = Pattern.compile(
        "(?:(?:你|您)?已(?:支付|付款)[ \\t]*:?[ \\t]*)?" +
            CURRENCY + "?[ \\t]*" + NUMBER + "[ \\t]*(?:元)?")
    private const val FIELD_END = "(?=\\R|[;；。]|[\\s,]+(?:" + FIELD_LABEL + ")\\s*:|$)"
    private val LABELED_SHOP = Pattern.compile(
        "(?:^|[\\s,:;；。!])(?:" + SHOP_LABEL + ")[ \\t]*[: ][ \\t]*([^\\r\\n]{1,120}?)" + FIELD_END)
    private val SENTENCE = Pattern.compile(
        "(?:你|您)(已(?:经)?)?(?:向|在)[ \\t]*(.{1,120}?)[ \\t]*(?:支付|付款|消费)(了|成功)?[ \\t]*[: ]?[ \\t]*" +
            CURRENCY + "?[ \\t]*" + NUMBER)
    private val DETAIL_LINE = Pattern.compile("^(?:" + FIELD_LABEL + ")\\s*:")
    private val ORDER = Pattern.compile(
        "(?:微信支付单号|支付宝交易号|支付单号|交易单号|交易号)\\s*:\\s*([A-Za-z0-9_-]{10,80})(?![A-Za-z0-9_-])")
    private val CONTROL = Pattern.compile("\\p{Cc}")

    fun sourceOf(packageName: String): Source? = when (packageName) {
        WECHAT_PACKAGE -> WECHAT
        ALIPAY_PACKAGE -> ALIPAY
        else -> null
    }

    fun notificationTitle(source: Source, title: String?, conversation: String?): String {
        val headline = normalize(title)
        val sender = normalize(conversation)
        return if (source == WECHAT && WECHAT_OVERVIEW.matcher(headline).matches() && weChatTitle(sender)) sender
        else headline
    }

    fun receiptLines(source: Source, title: String, lines: Array<out CharSequence?>?): String {
        val receipt = StringBuilder()
        var weChatReceipt = source == WECHAT && WECHAT_RECEIPT_HEADING.matcher(normalize(title)).find()
        for (line in lines.orEmpty()) {
            val detail = normalize(line?.toString())
            if (detail.isEmpty()) continue
            val heading = source == WECHAT && WECHAT_RECEIPT_HEADING.matcher(detail).find() &&
                (receipt.isEmpty() || "微信支付".contentEquals(receipt))
            val receiptField = weChatReceipt && (WECHAT_RECEIPT_DETAIL.matcher(detail).lookingAt() ||
                DISPLAYED_AMOUNT.matcher(detail).matches() || EXCLUDED.matcher(detail).find())
            // Inbox-style notifications can contain different messages.
            if (receipt.isNotEmpty() && !heading && !DETAIL_LINE.matcher(detail).find() && !receiptField) return ""
            if (receipt.isNotEmpty()) receipt.append('\n')
            weChatReceipt = weChatReceipt || heading
            receipt.append(detail)
        }
        return receipt.toString()
    }

    fun parse(source: Source?, title: String?, vararg bodies: String?): Result {
        if (source == null) return Result(Status.UNRELATED)
        val headline = normalize(title)
        var best: Result? = null
        for (body in bodies) {
            val details = normalize(body)
            if (details.isEmpty()) continue
            val result = inspect(source, headline, details)
            if (result.status == Status.EXCLUDED) return result
            if (best == null || result.status.ordinal > best.status.ordinal) best = result
        }
        return best ?: inspect(source, headline, "")
    }

    private fun inspect(source: Source, title: String, body: String): Result {
        val receiptInBody = source == WECHAT && WECHAT_RECEIPT_HEADING.matcher(body).find()
        val hasPaymentSender = source == WECHAT && WECHAT_SENDER.matcher(body).find()
        if (source == WECHAT && !weChatTitle(title) &&
            !(WECHAT_OVERVIEW.matcher(title).matches() && (receiptInBody || hasPaymentSender))
        ) return Result(Status.UNRELATED)

        val receipt = receiptInBody || (source == WECHAT && WECHAT_RECEIPT_HEADING.matcher(title).find())
        val paymentBody = if (hasPaymentSender) WECHAT_SENDER.matcher(body).replaceFirst("").trim() else body
        val message = title + "\n" + paymentBody
        if (EXCLUDED.matcher(message).find()) return Result(Status.EXCLUDED)

        val sentence = SENTENCE.matcher(message)
        val hasSentence = sentence.find()
        val completed = hasSentence && (sentence.group(1) != null || sentence.group(3) != null)
        val standalone = if (source == WECHAT && (title == "微信支付" || receipt || hasPaymentSender)) {
            val matcher = WECHAT_SHORT_PAYMENT.matcher(paymentBody)
            if (matcher.matches()) matcher.group(1) else null
        } else null
        if (standalone == null && !completed && !OUTGOING.matcher(message).find()) return Result(Status.UNCONFIRMED)

        val amount = first(REAL_AMOUNT, message) ?: first(LABELED_AMOUNT, message)
            ?: (if (hasSentence) sentence.group(4) else first(PAID_IN_SENTENCE, message))
            ?: standalone ?: singleAmount(if (receipt) WECHAT_RECEIPT_AMOUNT else DISPLAYED_AMOUNT, message)
        val rawMerchant = first(LABELED_SHOP, message) ?: if (hasSentence) sentence.group(2) else null
        val merchant = rawMerchant?.let { CONTROL.matcher(it).replaceAll(" ").trim() }
            ?.takeIf { it.length <= 120 && it.codePoints().anyMatch(Character::isLetterOrDigit) }.orEmpty()
        val cents = if (amount == null) 0L else try {
            Money.parse(amount)
        } catch (_: IllegalArgumentException) {
            0L
        }
        if (cents == 0L) return Result(if (merchant.isEmpty()) Status.MISSING_DETAILS else Status.MISSING_AMOUNT)
        val status = if (merchant.isEmpty()) Status.MATCHED_WITHOUT_MERCHANT else Status.MATCHED
        return Result(status, Payment(cents, merchant, source, first(ORDER, message)))
    }

    private fun weChatTitle(title: String): Boolean = WECHAT_TITLE.matcher(title).find() ||
        WECHAT_SENDER.matcher(title).find() || PAYMENT_TITLE.matcher(title).find() || WECHAT_DEBIT_TITLE.matcher(title).find()

    private fun first(pattern: Pattern, value: String): String? {
        val matcher = pattern.matcher(value)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun singleAmount(pattern: Pattern, value: String): String? {
        val matcher = pattern.matcher(value)
        if (!matcher.find()) return null
        val amount = matcher.group(1)
        return if (matcher.find()) null else amount
    }

    private fun normalize(value: String?): String = Normalizer.normalize(value.orEmpty(), Normalizer.Form.NFKC).trim()

    enum class Status(val description: String) {
        UNRELATED("未识别为支付通知"),
        UNCONFIRMED("未识别到付款成功提示"),
        MISSING_DETAILS("缺少可识别的金额和消费对象"),
        MISSING_AMOUNT("缺少可识别的金额"),
        EXCLUDED("收款、退款或未完成的交易，已跳过"),
        MATCHED_WITHOUT_MERCHANT("已自动记账，可补充用途"),
        MATCHED("已自动记账"),
    }

    data class Result(val status: Status, val payment: Payment? = null)
    data class Payment(val amountCents: Long, val merchant: String, val source: Source, val orderNumber: String?)
}
