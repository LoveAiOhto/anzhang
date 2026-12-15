import { spawnSync } from 'node:child_process'
import { copyFileSync, cpSync, existsSync, mkdirSync, readFileSync, readdirSync, unlinkSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { basename, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const [phase, outputDir, sdkPath, platform, toolsVersion, minSdk, ...configuration] = process.argv.slice(2)
const debug = configuration.at(-1) === 'true'
const project = fileURLToPath(new URL('.', import.meta.url))
const windows = process.platform === 'win32'
const target = resolve(outputDir)
const android = join(target, 'android')
const sdkTools = join(sdkPath, 'build-tools', toolsVersion)
const platformJar = join(sdkPath, 'platforms', 'android-' + platform, 'android.jar')

function executable(name) {
  return name + (windows ? '.exe' : '')
}

function jdk(name) {
  return process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', executable(name)) : executable(name)
}

function run(command, args, cwd = project) {
  const result = spawnSync(command, args, { cwd, stdio: 'inherit', windowsHide: true })
  if (result.error) throw result.error
  if (result.status !== 0) throw new Error(command + ' exited with ' + (result.status ?? result.signal))
}

function npm(args, web) {
  if (windows) {
    run('cmd.exe', ['/d', '/c', 'npm.cmd', ...args], web)
  } else {
    run('npm', args, web)
  }
}

function requireFile(path) {
  if (!existsSync(path)) throw new Error('Missing Android SDK component: ' + path)
  return path
}

function mysqlResources(jars) {
  const driver = jars.find(file => basename(file).startsWith('mysql-connector-j-'))
  if (!driver) throw new Error('MySQL JDBC driver is missing from the Android runtime')
  const directory = join(android, 'jdbc-resources')
  const resources = [
    'com/mysql/cj/LocalizedErrorMessages.properties',
    'com/mysql/cj/TlsSettings.properties',
    'com/mysql/cj/util/TimeZoneMapping.properties',
  ]
  mkdirSync(directory, { recursive: true })
  run(jdk('jar'), ['xf', driver, ...resources], directory)
  return resources.flatMap(file => ['-C', directory, requireFile(join(directory, file)) && file])
}

function extractJarResources(jar, root) {
  const listing = spawnSync(jdk('jar'), ['tf', jar], { encoding: 'utf8' })
  if (listing.status !== 0) throw new Error('Could not inspect JDBC driver ' + jar)
  const files = listing.stdout.split(/\r?\n/).filter(file =>
    file && !file.endsWith('/') && !file.endsWith('.class') && !file.startsWith('META-INF/'))
  if (files.length === 0) return []
  run(jdk('jar'), ['xf', jar, ...files], root)
  return files.flatMap(file => ['-C', root, file])
}

function writeResourceIds(idsFile) {
  const groups = new Map()
  for (const line of readFileSync(idsFile, 'utf8').split(/\r?\n/)) {
    const resource = /^cn\.anzuo\.ledger:([a-z][a-z0-9_]*)\/(\S+) = (0x[0-9a-f]+)$/i.exec(line.trim())
    if (!resource) continue
    const [, type, name, id] = resource
    if (!groups.has(type)) groups.set(type, [])
    groups.get(type).push('        const val ' + name.replaceAll('.', '_') + ' = ' + id)
  }
  if (!groups.has('drawable') || !groups.has('string')) throw new Error('Could not read the generated resource IDs')
  const source = ['package cn.anzuo.ledger', '', 'internal object R {']
  for (const [type, values] of groups) source.push('    object ' + type + ' {', ...values, '    }')
  source.push('}', '')
  const output = join(target, 'generated-sources', 'android')
  mkdirSync(output, { recursive: true })
  writeFileSync(join(output, 'R.kt'), source.join('\n'))
}

function prepare() {
  const aapt = requireFile(join(sdkTools, executable('aapt2')))
  const resources = join(android, 'resources.zip')
  const ids = join(android, 'resource-ids.txt')
  const manifest = join(project, 'src', 'main', 'AndroidManifest.xml')
  mkdirSync(android, { recursive: true })
  const web = join(target, 'web-build')
  mkdirSync(web, { recursive: true })
  for (const entry of ['package.json', 'package-lock.json', 'vite.config.js', 'src', 'public']) {
    cpSync(join(project, 'web', entry), join(web, entry), { recursive: true })
  }
  npm(['ci', '--prefer-offline', '--no-audit', '--no-fund'], web)
  npm(['run', 'build', '--', '--outDir', join(android, 'assets', 'web')], web)
  run(aapt, ['compile', '--dir', join(project, 'src', 'main', 'res'), '-o', resources])
  run(aapt, [
    'link', '-I', requireFile(platformJar), '--manifest', manifest,
    '--min-sdk-version', minSdk, '--target-sdk-version', platform,
    '--version-code', configuration[0], '--version-name', configuration[1],
    ...(debug ? ['--debug-mode'] : []), '--emit-ids', ids,
    '-o', join(android, 'linked-resources.zip'), resources,
  ])
  writeResourceIds(ids)
}

function packageApk() {
  const java = jdk('java')
  const d8 = requireFile(join(sdkTools, 'lib', 'd8.jar'))
  const signer = requireFile(join(sdkTools, 'lib', 'apksigner.jar'))
  const zipalign = requireFile(join(sdkTools, executable('zipalign')))
  const dex = join(android, 'dex')
  const runtime = join(android, 'runtime')
  const jars = readdirSync(runtime)
    .filter(file => file.endsWith('.jar') && file !== 'checker-qual-3.49.5.jar')
    .map(file => join(runtime, file))
  const unsigned = join(android, 'linked-resources.zip')
  const linked = join(android, 'with-dex.zip')
  const aligned = join(android, 'aligned.zip')
  const apk = join(target, 'anzuo.apk')

  mkdirSync(dex, { recursive: true })
  for (const file of readdirSync(dex).filter(file => /^classes[0-9]*\.dex$/.test(file))) {
    unlinkSync(join(dex, file))
  }
  const classes = join(target, 'classes')
  if (!existsSync(join(classes, 'cn', 'anzuo', 'ledger', 'MainActivity.class'))) throw new Error('No Android activity was compiled')
  run(jdk('jar'), ['cf', join(android, 'app-classes.jar'), '-C', classes, '.'])
  run(java, ['-cp', d8, 'com.android.tools.r8.D8', '--release', '--min-api', minSdk,
    '--lib', requireFile(platformJar), '--output', dex, join(android, 'app-classes.jar'), ...jars])
  const dexFiles = readdirSync(dex).filter(file => /^classes[0-9]*\.dex$/.test(file))
  if (dexFiles.length === 0) throw new Error('D8 did not produce any DEX files')
  copyFileSync(unsigned, linked)
  // jar writes portable ZIP entry names for WebView assets on Windows.
  const jdbcResources = jars.flatMap(jar => extractJarResources(jar, android))
  run(jdk('jar'), ['uf', linked, '-C', android, 'assets',
    ...dexFiles.flatMap(file => ['-C', dex, file]), ...jdbcResources])
  run(zipalign, ['-f', '4', linked, aligned])

  const signing = debug ? debugSigning() : releaseSigning()
  run(java, ['-jar', signer, 'sign', ...signing, '--v4-signing-enabled', 'false', '--out', apk, aligned])
  run(zipalign, ['-c', '4', apk])
  run(java, ['-jar', signer, 'verify', apk])
  console.log('APK: ' + apk)
}

function debugSigning() {
  const key = join(process.env.ANDROID_USER_HOME || join(homedir(), '.android'), 'debug.keystore')
  if (!existsSync(key)) {
    mkdirSync(resolve(key, '..'), { recursive: true })
    run(jdk('keytool'), ['-genkeypair', '-keystore', key, '-storepass', 'android', '-keypass', 'android',
      '-alias', 'androiddebugkey', '-dname', 'CN=Android Debug,O=Android,C=US', '-keyalg', 'RSA',
      '-keysize', '2048', '-validity', '10000'])
  }
  return ['--ks', key, '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'pass:android', '--key-pass', 'pass:android']
}

function releaseSigning() {
  const { ANZUO_KEYSTORE, ANZUO_KEY_ALIAS, ANZUO_STORE_PASSWORD, ANZUO_KEY_PASSWORD } = process.env
  if (!ANZUO_KEYSTORE || !ANZUO_KEY_ALIAS || !ANZUO_STORE_PASSWORD || !ANZUO_KEY_PASSWORD) {
    throw new Error('Release signing needs ANZUO_KEYSTORE, ANZUO_KEY_ALIAS, ANZUO_STORE_PASSWORD and ANZUO_KEY_PASSWORD')
  }
  return ['--ks', resolve(ANZUO_KEYSTORE), '--ks-key-alias', ANZUO_KEY_ALIAS, '--ks-pass', 'env:ANZUO_STORE_PASSWORD',
    '--key-pass', 'env:ANZUO_KEY_PASSWORD']
}

if (phase === 'prepare') prepare()
else if (phase === 'package') packageApk()
else throw new Error('Expected prepare or package')
