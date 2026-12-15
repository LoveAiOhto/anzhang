<script setup>
import { Cell, CellGroup } from 'vant'

defineProps({
  browser: Boolean,
  dataLabel: { type: String, required: true },
  error: { type: String, default: '' },
})
const emit = defineEmits(['open'])
</script>

<template>
  <p v-if="error" class="message error" role="alert">{{ error }}</p>
  <section class="settings-group">
    <h2>个性化</h2>
    <CellGroup>
      <Cell
        title="外观与图片"
        label="应用颜色、卡片风格和本地背景"
        icon="photo-o"
        is-link
        @click="emit('open', 'appearance')"
        @keydown.enter.prevent="emit('open', 'appearance')"
      />
    </CellGroup>
  </section>
  <section class="settings-group">
    <h2>记账提醒</h2>
    <CellGroup>
      <Cell
        title="提醒与限额"
        :label="browser ? '每日消费限额' : '支付通知、每日限额和提醒权限'"
        icon="bell"
        is-link
        @click="emit('open', 'notifications')"
        @keydown.enter.prevent="emit('open', 'notifications')"
      />
    </CellGroup>
  </section>
  <section class="settings-group">
    <h2>数据存储</h2>
    <CellGroup>
      <Cell
        title="数据连接"
        :label="dataLabel"
        icon="records-o"
        is-link
        @click="emit('open', 'data')"
        @keydown.enter.prevent="emit('open', 'data')"
      />
    </CellGroup>
  </section>
</template>
