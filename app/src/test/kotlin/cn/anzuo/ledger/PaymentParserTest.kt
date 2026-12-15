package cn.anzuo.ledger

import cn.anzuo.ledger.Expense.Source.ALIPAY
import cn.anzuo.ledger.Expense.Source.WECHAT
import cn.anzuo.ledger.PaymentParser.Status.EXCLUDED
import cn.anzuo.ledger.PaymentParser.Status.MATCHED_WITHOUT_MERCHANT
import cn.anzuo.ledger.PaymentParser.Status.MISSING_AMOUNT
import cn.anzuo.ledger.PaymentParser.Status.MISSING_DETAILS
import cn.anzuo.ledger.PaymentParser.Status.UNRELATED
import cn.anzuo.ledger.PaymentParser.Status.UNCONFIRMED
import org.junit.Assert.assertEquals
import org.junit.Test

class PaymentParserTest {
    private val cardReceipt =
        "微信支付凭证\n使用示例银行储蓄卡(1234)支付\n¥16.80\n交易详情"

    @Test
    fun parsesWeChatSuccessWithMerchantAndPaidAmount() {
        val payment = checkNotNull(PaymentParser.parse(
                WECHAT, "微信支付", "支付成功\n商户名称：杭州便利店\n实付金额：¥12.50").payment)
        assertEquals(1250L, payment.amountCents)
        assertEquals("杭州便利店", payment.merchant)
        assertEquals(WECHAT, payment.source)
    }

    @Test
    fun parsesAlipaySuccess() {
        val payment = checkNotNull(PaymentParser.parse(
                ALIPAY, "支付宝", "付款成功，收款方：咖啡店，实付：6.00").payment)
        assertEquals(600L, payment.amountCents)
        assertEquals("咖啡店", payment.merchant)
        assertEquals(ALIPAY, payment.source)
    }

    @Test
    fun ignoresRefundsAndIncomingTransfers() {
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信支付", "退款成功\n商户：商城\n金额：10").status)
        assertEquals(EXCLUDED, PaymentParser.parse(ALIPAY, "支付宝", "收款到账\n付款方：朋友\n金额：10").status)
    }

    @Test
    fun rejectsUnsupportedPackage() {
        val source = PaymentParser.sourceOf("com.example.other")
        assertEquals(UNRELATED, PaymentParser.parse(source, "支付成功", "商户：店").status)
    }

    @Test
    fun readsPaymentSenderFromGenericWeChatNotification() {
        val payment = checkNotNull(PaymentParser.parse(WECHAT, "微信 (1条新消息)", "微信支付：你向早餐店支付了￥8.00元").payment)
        assertEquals("早餐店", payment.merchant)
        assertEquals(800L, payment.amountCents)
    }

    @Test
    fun readsPaymentSenderFromConversationTitle() {
        val title = PaymentParser.notificationTitle(WECHAT, "微信", "微信支付")
        val payment = checkNotNull(PaymentParser.parse(WECHAT, title, "你已向面包店付款12.50元").payment)
        assertEquals("面包店", payment.merchant)
        assertEquals(1250L, payment.amountCents)
    }

    @Test
    fun recordsWeChatPaidNotificationWithMessageCount() {
        val body = "[2条]微信支付：已支付¥6.13"
        for (title in listOf("微信支付", "微信 (2条新消息)")) {
            val result = PaymentParser.parse(WECHAT, title, body)
            assertEquals(MATCHED_WITHOUT_MERCHANT, result.status)
            assertEquals(613L, result.payment!!.amountCents)
        }
        val result = PaymentParser.parse(WECHAT, "微信支付", "已支付¥6.13")
        assertEquals(613L, result.payment!!.amountCents)
    }

    @Test
    fun recordsCompletedWeChatAutomaticDebits() {
        val messages = listOf(
            "微信支付" to "扣款成功¥6.13",
            "微信 (5条新消息)" to "[5条]微信支付：已扣款￥6.13",
            "微信支付" to "已自动扣费 6.13 元",
            "微信支付" to "您已成功自动扣款¥6.13\n下次将自动扣费",
            "微信支付自动扣费成功" to "扣费金额：￥6.13",
            "扣款成功" to "¥6.13",
        )
        for ((title, body) in messages) {
            val result = PaymentParser.parse(WECHAT, title, body)
            assertEquals(body, MATCHED_WITHOUT_MERCHANT, result.status)
            assertEquals(613L, checkNotNull(result.payment).amountCents)
        }
    }

    @Test
    fun readsWeChatDebitFields() {
        val title = "微信支付自动扣费通知"
        val receipt = PaymentParser.receiptLines(WECHAT, title, arrayOf(
            "已扣款", "商户名称：会员服务", "扣费金额：¥19.90", "扣费时间：12:05",
            "微信支付单号：20261215001234",
        ))
        val payment = checkNotNull(PaymentParser.parse(WECHAT, title, receipt).payment)
        assertEquals(1990L, payment.amountCents)
        assertEquals("会员服务", payment.merchant)
        assertEquals("20261215001234", payment.orderNumber)
    }

    @Test
    fun ignoresUncompletedWeChatAutomaticDebits() {
        val title = "微信支付自动扣费通知"
        for (body in listOf("即将自动扣款¥6.13", "自动扣费失败¥6.13", "已扣款¥6.13\n退款成功")) {
            assertEquals(body, EXCLUDED, PaymentParser.parse(WECHAT, title, body).status)
        }
        for (body in listOf("已签约自动扣费\n扣费金额：¥6.13", "是否已扣款¥6.13")) {
            assertEquals(body, UNCONFIRMED, PaymentParser.parse(WECHAT, title, body).status)
        }
        assertEquals(UNRELATED, PaymentParser.parse(WECHAT, "同事", "已扣款¥6.13").status)
    }

    @Test
    fun readsNotificationReceiptLines() {
        val receipt = PaymentParser.receiptLines(WECHAT, "微信支付凭证", arrayOf(
            "支付成功", "付款对象：地铁", "支付金额：￥3.00", "微信支付单号：20261210001234",
        ))
        val payment = checkNotNull(PaymentParser.parse(WECHAT, "微信支付凭证", "微信支付提醒", receipt).payment)
        assertEquals("地铁", payment.merchant)
        assertEquals(300L, payment.amountCents)
        assertEquals("20261210001234", payment.orderNumber)
    }

    @Test
    fun recordsCardReceiptWithoutMerchant() {
        val result = PaymentParser.parse(WECHAT, "微信支付", cardReceipt)
        assertEquals(MATCHED_WITHOUT_MERCHANT, result.status)
        assertEquals(1680L, result.payment!!.amountCents)
        assertEquals("", result.payment!!.merchant)
        assertEquals(WECHAT, result.payment!!.source)
    }

    @Test
    fun recordsTheReportedBankCardReceipt() {
        val body = "微信支付凭证\n使用工商银行储蓄卡(1234)支付\n¥16.80\n交易详情"
        val result = PaymentParser.parse(WECHAT, "微信支付", body)
        assertEquals(MATCHED_WITHOUT_MERCHANT, result.status)
        assertEquals(1680L, result.payment!!.amountCents)
        assertEquals("", result.payment!!.merchant)
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信支付",
                body + "\n退款成功").status)
    }

    @Test
    fun recordsCollapsedAndInboxCardReceipts() {
        val collapsed = checkNotNull(PaymentParser.parse(WECHAT, "微信", cardReceipt.replace('\n', ' ')).payment)
        assertEquals(1680L, collapsed.amountCents)
        val receipt = PaymentParser.receiptLines(WECHAT, "微信支付", cardReceipt.lines().toTypedArray())
        val inbox = checkNotNull(PaymentParser.parse(WECHAT, "微信支付", "", receipt).payment)
        assertEquals(collapsed, inbox)
    }

    @Test
    fun prefersMerchantFromAnotherNotificationView() {
        val payment = checkNotNull(PaymentParser.parse(WECHAT, "微信支付", cardReceipt,
                cardReceipt + "\n商户名称：便利店").payment)
        assertEquals("便利店", payment.merchant)
        assertEquals(1680L, payment.amountCents)
    }

    @Test
    fun skipsRefundEvenWhenTheOriginalReceiptIsPresent() {
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信支付",
                cardReceipt + "\n退款成功").status)
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信支付",
                cardReceipt, "退款成功\n退款金额：¥16.80").status)
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信支付凭证", "退款 ¥16.80\n交易详情").status)
    }

    @Test
    fun refusesIncompleteOrAmbiguousCardReceipts() {
        assertEquals(MISSING_DETAILS, PaymentParser.parse(WECHAT, "微信支付",
                cardReceipt + "\n¥12.80").status)
        assertEquals(MISSING_DETAILS, PaymentParser.parse(WECHAT, "微信支付",
                cardReceipt.replace("\n¥16.80", "")).status)
    }

    @Test
    fun recordsAmountWithoutMerchantOrCardDetails() {
        for (body in arrayOf("¥16.80", "16.80元", "16.80", "微信支付凭证\n¥16.80", "付款成功\n金额：￥16.80")) {
            val result = PaymentParser.parse(WECHAT, "微信支付", body)
            assertEquals(MATCHED_WITHOUT_MERCHANT, result.status)
            assertEquals(1680L, result.payment!!.amountCents)
            assertEquals("", result.payment!!.merchant)
        }
        assertEquals(UNRELATED, PaymentParser.parse(WECHAT, "微信", "¥16.80").status)
        assertEquals(1680L, PaymentParser.parse(WECHAT, "微信", "微信支付：¥16.80").payment!!.amountCents)
        assertEquals(1680L, PaymentParser.parse(WECHAT, "微信", "微信支付凭证¥16.80").payment!!.amountCents)
    }

    @Test
    fun reportsWhichFieldIsMissing() {
        assertEquals(990L, PaymentParser.parse(WECHAT, "微信支付",
                "支付成功\n金额：9.90\n商户：\n交易号：20261210000012").payment!!.amountCents)
        assertEquals(MISSING_AMOUNT,
                PaymentParser.parse(WECHAT, "微信支付", "付款成功\n优惠金额：1.00\n消费对象：便利店").status)
        assertEquals(MISSING_AMOUNT,
                PaymentParser.parse(WECHAT, "微信支付", "支付成功\n金额：100,000,000元\n商户：便利店").status)
        assertEquals(MISSING_AMOUNT,
                PaymentParser.parse(WECHAT, "微信支付", "支付成功\n2026年12月10日\n商户名称：便利店").status)
    }

    @Test
    fun readsSingleDisplayedAmountFromReceipt() {
        val payment = checkNotNull(PaymentParser.parse(WECHAT, "微信支付凭证", "￥14.20\n收款方：便利店").payment)
        assertEquals(1420L, payment.amountCents)
        assertEquals("便利店", payment.merchant)
        assertEquals(MISSING_AMOUNT, PaymentParser.parse(WECHAT, "微信支付凭证",
                "￥14.20\n￥20.00\n收款方：便利店").status)
    }

    @Test
    fun rejectsChatAndPaymentRequests() {
        assertEquals(UNRELATED, PaymentParser.parse(WECHAT, "同事", "你向早餐店支付了￥8.00元").status)
        assertEquals(UNRELATED, PaymentParser.parse(WECHAT, "微信", "你向早餐店支付了￥8.00元").status)
        assertEquals(UNRELATED, PaymentParser.parse(WECHAT, "同事", "[2条]微信支付：已支付¥6.13").status)
        assertEquals(UNCONFIRMED, PaymentParser.parse(WECHAT, "微信支付", "请您向早餐店付款8元").status)
        assertEquals(UNCONFIRMED, PaymentParser.parse(WECHAT, "微信", "[2条]微信支付：是否已支付¥6.13").status)
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信", "[2条]微信支付：待支付¥6.13").status)
        assertEquals(EXCLUDED, PaymentParser.parse(WECHAT, "微信支付", "[2条]微信支付：已支付¥6.13\n退款成功").status)
        assertEquals("", PaymentParser.receiptLines(WECHAT, "微信",
                arrayOf("陌生人：付款成功", "另一条未读消息")))
    }
}
