<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { Cell, CellGroup } from 'vant'
import { init, use } from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([BarChart, LineChart, PieChart, GridComponent, TooltipComponent, CanvasRenderer])

const props = defineProps({
  trend: { type: Object, default: null },
  error: { type: String, default: '' },
  chartType: { type: String, required: true },
  active: Boolean,
  theme: { type: Object, required: true },
})
const emit = defineEmits(['day'])
const days = computed(() => props.trend?.days ?? [])
const hasSpending = computed(() => days.value.some(day => day.amountCents > 0))
const money = new Intl.NumberFormat('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const total = computed(() => formatMoney(days.value.reduce((sum, day) => sum + day.amountCents, 0) / 100))
const chartHost = ref(null)
let chart

function formatMoney(yuan) {
  return '¥' + money.format(yuan)
}

function shortDate(date) {
  const [, month, day] = date.split('-')
  return Number(month) + '/' + Number(day)
}

function chartOptions() {
  const palette = props.theme
  const accent = palette['--accent']
  const data = days.value.map(day => ({
    date: day.date,
    name: shortDate(day.date),
    value: day.amountCents / 100,
  }))
  const base = {
    animation: !matchMedia('(prefers-reduced-motion: reduce)').matches,
    tooltip: {
      trigger: 'item',
      triggerOn: 'mousemove|click',
      confine: true,
      renderMode: 'richText',
      backgroundColor: palette['--surface'],
      borderColor: palette['--border'],
      textStyle: { color: palette['--text'] },
      valueFormatter: formatMoney,
    },
  }

  if (props.chartType === 'pie') {
    return {
      ...base,
      color: [accent, '#447f9f', '#a46039', '#8055a0', '#287e75', '#ad5069', '#546d90'],
      series: [{
        type: 'pie',
        radius: '68%',
        data: data.filter(point => point.value > 0),
        label: { color: palette['--text'], formatter: '{b}' },
        itemStyle: { borderColor: palette['--surface'], borderWidth: 2 },
      }],
    }
  }

  const axisLabel = { color: palette['--muted'], fontSize: 11 }
  return {
    ...base,
    color: [accent],
    grid: { top: 14, right: 12, bottom: 27, left: 53 },
    xAxis: {
      type: 'category',
      data: data.map(point => point.name),
      axisLabel,
      axisTick: { show: false },
      axisLine: { lineStyle: { color: palette['--border'] } },
    },
    yAxis: {
      type: 'value',
      splitNumber: 4,
      axisLabel: { ...axisLabel, formatter: '¥{value}' },
      splitLine: { lineStyle: { color: palette['--border'] } },
    },
    series: [props.chartType === 'line'
      ? { type: 'line', data, smooth: true, symbol: 'circle', symbolSize: 7, areaStyle: { opacity: .12 } }
      : { type: 'bar', data, barMaxWidth: 26, itemStyle: { borderRadius: [5, 5, 0, 0] } }],
  }
}

function updateChart() {
  if (!chartHost.value) {
    chart?.dispose()
    chart = undefined
    return
  }
  if (!props.active) return
  if (!chart) {
    chart = init(chartHost.value)
    chart.on('click', 'series', ({ data }) => {
      if (data?.date) emit('day', data.date)
    })
  }
  chart.setOption(chartOptions(), { notMerge: true })
  chart.resize()
}

function resizeChart() {
  chart?.resize()
}

watch([chartHost, days, () => props.chartType, () => props.active, () => props.theme], updateChart, { flush: 'post' })
onMounted(() => window.addEventListener('resize', resizeChart))
onUnmounted(() => {
  window.removeEventListener('resize', resizeChart)
  chart?.dispose()
})
</script>

<template>
  <p v-if="error" class="message error" role="alert">{{ error }}</p>
  <p v-if="!trend && !error" class="message loading" role="status">正在读取趋势…</p>
  <template v-if="trend">
    <section class="panel trend-card" aria-label="最近七天支出趋势">
      <div class="trend-summary">
        <h2>最近七天支出</h2>
        <strong>{{ total }}</strong>
      </div>
      <div v-if="hasSpending" ref="chartHost" class="trend-chart" aria-hidden="true" />
      <p v-else class="trend-empty">最近七天暂无支出</p>
    </section>
    <section class="settings-group trend-details">
      <h2>每日支出</h2>
      <CellGroup>
        <Cell
          v-for="day in [...days].reverse()"
          :key="day.date"
          :title="day.date"
          :value="day.total"
          is-link
          @click="emit('day', day.date)"
          @keydown.enter.prevent="emit('day', day.date)"
        />
      </CellGroup>
    </section>
  </template>
</template>
