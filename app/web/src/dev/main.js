import { createApp } from 'vue'
import App from '../App.vue'
import '../styles.css'
import { connectBrowserLedger } from './ledger'

createApp(App, { browser: true, connect: connectBrowserLedger }).mount('#app')
