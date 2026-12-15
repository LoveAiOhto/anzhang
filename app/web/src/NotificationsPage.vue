<script setup>
import { ref, watch } from 'vue'
import { Button, Tag } from 'vant'

const props = defineProps({
  browser: Boolean,
  active: Boolean,
  settings: { type: Object, default: null },
  error: { type: String, default: '' },
  request: { type: Function, required: true },
})
const emit = defineEmits(['settings'])
const busy = ref(false)
const budget = ref('')
const message = ref('')
const actionError = ref('')

watch(() => props.settings?.budgetInput, (amount, previous) => {
  if (budget.value === (previous ?? '')) budget.value = amount ?? ''
}, { immediate: true })

watch(() => props.active, active => {
  if (!active) return
  message.value = ''
  actionError.value = ''
  if (!busy.value) budget.value = props.settings?.budgetInput ?? ''
})

async function openPermission(name) {
  actionError.value = ''
  try {
    await props.request(name)
  } catch (problem) {
    actionError.value = problem.message
  }
}

async function saveBudget() {
  if (busy.value) return
  busy.value = true
  message.value = ''
  actionError.value = ''
  try {
    const result = await props.request('saveBudget', { amount: budget.value })
    budget.value = result.budgetInput ?? ''
    emit('settings', result)
    message.value = result.budgetInput ? '每日限额已保存' : '每日限额已关闭'
    if (!props.browser && result.budgetInput && !result.budgetCanNotify && props.active) {
      await openPermission('budgetPermission')
    }
  } catch (problem) {
    actionError.value = problem.message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <p v-if="error || actionError" class="message error" role="alert">{{ actionError || error }}</p>
  <section class="panel setting-card">
    <div class="section-heading">
      <h2>每日消费限额</h2>
      <Tag v-if="settings?.budgetInput" type="primary" round>已启用</Tag>
    </div>
    <p>{{ browser ? '留空即可关闭。' : '当天支出达到限额时提醒一次。留空即可关闭。' }}</p>
    <form @submit.prevent="saveBudget">
      <label for="budget-amount">限额金额（元）</label>
      <input id="budget-amount" v-model="budget" inputmode="decimal" maxlength="15" placeholder="0.00">
      <Button block type="primary" native-type="submit" :loading="busy" :disabled="!settings">保存限额</Button>
    </form>
    <p v-if="message" class="status-text" role="status">{{ message }}</p>
    <Button
      v-if="!browser"
      block
      plain
      icon="setting-o"
      :disabled="!settings"
      @click="openPermission('budgetPermission')"
    >{{ settings?.budgetCanNotify ? '管理提醒通知' : '开启提醒通知' }}</Button>
  </section>

  <section v-if="!browser" class="panel setting-card">
    <div class="section-heading">
      <h2>支付通知</h2>
      <Tag v-if="settings" :type="settings.listenerAllowed ? 'success' : 'warning'" round>
        {{ settings.listenerAllowed ? '已授权' : '待授权' }}
      </Tag>
    </div>
    <p>{{ settings?.captureLabel ?? '正在读取通知权限' }}</p>
    <dl v-if="settings">
      <dt>微信支付</dt><dd>{{ settings.wechat }}</dd>
      <dt>支付宝</dt><dd>{{ settings.alipay }}</dd>
    </dl>
    <Button block plain @click="openPermission('access')">管理通知访问</Button>
  </section>
</template>
