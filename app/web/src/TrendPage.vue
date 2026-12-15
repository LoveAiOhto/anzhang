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
const holdDuration = 1500
const moveTolerance = 10
let chart
let chartPress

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
      triggerOn: 'none',
      confine: true,
      hideDelay: 0,
      renderMode: 'richText',
      backgroundColor: palette['--surface'],
      borderColor: palette['--border'],
      textStyle: { color: palette['--text'] },
      formatter: ({ data: point }) => point.date + '\n' + formatMoney(point.value),
    },
  }

  if (props.chartType === 'pie') {
    return {
      ...base,
      color: [accent, '#447f9f', '#a46039', '#8055a0', '#287e75', '#ad5069', '#546d90'],
      series: [{
        type: 'pie',
        radius: '54%',
        data: data.filter(point => point.value > 0),
        label: {
          color: palette['--text'],
          formatter: ({ data: point }) => point.date,
          fontSize: 10,
          lineHeight: 12,
          alignTo: 'edge',
          edgeDistance: 5,
          width: 60,
          overflow: 'break',
        },
        labelLine: { length: 8, length2: 9 },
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
      ? { type: 'line', data, smooth: true, showAllSymbol: true, symbol: 'circle', symbolSize: 7, areaStyle: { opacity: .12 } }
      : { type: 'bar', data, barMaxWidth: 26, itemStyle: { borderRadius: [5, 5, 0, 0] } }],
  }
}

function cancelChartPress() {
  if (!chartPress) return
  clearTimeout(chartPress.timer)
  chartPress = undefined
}

function openHeldDay() {
  const day = chartPress?.date
  cancelChartPress()
  if (day && props.active) emit('day', day)
}

function prepareChartPress(pointer) {
  cancelChartPress()
  if (!chart || !props.active || !pointer.isPrimary || pointer.button !== 0) return
  chart.dispatchAction({ type: 'hideTip' })
  chartPress = {
    pointerId: pointer.pointerId,
    x: pointer.clientX,
    y: pointer.clientY,
    startedAt: performance.now(),
  }
  if (props.chartType === 'pie') return

  const { left, top } = chartHost.value.getBoundingClientRect()
  const point = [pointer.clientX - left, pointer.clientY - top]
  if (!chart.containPixel({ gridIndex: 0 }, point)) return
  const index = chart.convertFromPixel({ xAxisIndex: 0 }, point[0])
  startChartPress(days.value[index]?.date, index)
}

function startChartPress(date, dataIndex) {
  if (!chartPress || chartPress.date || !date) return
  chartPress.date = date
  chartPress.dataIndex = dataIndex
  chartPress.timer = setTimeout(openHeldDay, holdDuration)
}

function cancelMovedPress(event) {
  if (chartPress?.pointerId === event.pointerId &&
      Math.hypot(event.clientX - chartPress.x, event.clientY - chartPress.y) > moveTolerance) {
    cancelChartPress()
  }
}

function finishChartPress(event) {
  cancelMovedPress(event)
  if (chartPress?.pointerId !== event.pointerId) return
  if (!chartPress.date) {
    cancelChartPress()
    return
  }
  if (performance.now() - chartPress.startedAt >= holdDuration) {
    openHeldDay()
    return
  }
  const { dataIndex } = chartPress
  cancelChartPress()
  chart.dispatchAction({ type: 'showTip', seriesIndex: 0, dataIndex })
}

function updateChart() {
  cancelChartPress()
  chart?.dispatchAction({ type: 'hideTip' })
  if (!chartHost.value) {
    chart?.dispose()
    chart = undefined
    return
  }
  if (!props.active) return
  if (!chart) {
    chart = init(chartHost.value, null, { pointerSize: 24 })
    chart.on('mousedown', 'series', ({ data, dataIndex }) => startChartPress(data?.date, dataIndex))
  }
  chart.setOption(chartOptions(), { notMerge: true })
  chart.resize()
}

function resizeChart() {
  cancelChartPress()
  chart?.dispatchAction({ type: 'hideTip' })
  chart?.resize()
}

watch([chartHost, days, () => props.chartType, () => props.active, () => props.theme], updateChart, { flush: 'post' })
onMounted(() => {
  window.addEventListener('resize', resizeChart)
  window.addEventListener('blur', cancelChartPress)
  document.addEventListener('visibilitychange', cancelChartPress)
})
onUnmounted(() => {
  cancelChartPress()
  window.removeEventListener('resize', resizeChart)
  window.removeEventListener('blur', cancelChartPress)
  document.removeEventListener('visibilitychange', cancelChartPress)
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
      <div
        v-if="hasSpending"
        ref="chartHost"
        class="trend-chart"
        aria-hidden="true"
        @pointerdown.capture="prepareChartPress"
        @pointermove="cancelMovedPress"
        @pointerup="finishChartPress"
        @pointercancel="cancelChartPress"
        @pointerleave="cancelChartPress"
        @contextmenu.prevent
      />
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
