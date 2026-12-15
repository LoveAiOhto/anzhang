package cn.anzuo.ledger

import java.util.UUID

internal data class Expense(
    val id: String,
    val amountCents: Long,
    val merchant: String,
    val note: String,
    val source: Source,
    val occurredAt: Long,
) {
    init {
        require(UUID.fromString(id).toString() == id)
        require(amountCents in 1..Money.MAX_CENTS && occurredAt in 1..253_402_300_799_999L)
        require(merchant.length <= 120 && note.length <= 120)
    }

    enum class Source(val label: String) {
        WECHAT("微信支付"), ALIPAY("支付宝"), MANUAL("手动")
    }

    companion object {
        const val LEGACY_WECHAT_MERCHANT = "微信支付（未提供商户）"

        fun merchantName(source: Source, merchant: String): String =
            if (source == Source.WECHAT && merchant == LEGACY_WECHAT_MERCHANT) "" else merchant
    }
}
