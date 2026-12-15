export const earliestLedgerDate = '1970-01-02'

export function dateText(date) {
  return [date.getFullYear(), date.getMonth() + 1, date.getDate()]
    .map((part, index) => String(part).padStart(index === 0 ? 4 : 2, '0'))
    .join('-')
}

export function parseAmount(input) {
  const value = input.trim().normalize('NFKC')
  if (!/^(?:[0-9]{1,3}(?:,[0-9]{3}){1,2}|[0-9]{1,8})(?:\.[0-9]{1,2})?$/.test(value)) {
    throw new Error('金额最多八位整数、两位小数')
  }
  const cents = Math.round(Number(value.replace(/,/g, '')) * 100)
  if (cents <= 0) throw new Error('金额必须大于零')
  return cents
}
