// SPDX-License-Identifier: GPL-3.0-only
// Test-only harness: runs ArduPilot's unmodified Filter Review scripts (from a WebTools checkout that is
// not part of this repository) with a stubbed page, and writes what the page would have plotted.
// Usage: node oracle.js <webtools-checkout> <case-dir>
const fs = require('fs'), path = require('path'), vm = require('vm'), os = require('os')
const { pathToFileURL } = require('url')
const [root, caseDir] = process.argv.slice(2)
const rd = (p) => fs.readFileSync(path.join(root, p), 'utf8')

const html = rd('FilterReview/index.html')
const els = {}, radios = {}
function element(id) {
    const e = { id, value: '', disabled: false, style: {}, dataset: {}, innerHTML: '', textContent: '', _checked: false,
        constructor: { name: 'HTMLInputElement' }, on() {}, addEventListener() {}, querySelectorAll: () => [],
        hasAttribute: () => false, setAttribute() {}, getAttribute: () => null }
    e.parentElement = { style: {}, querySelectorAll: () => [] }
    e.firstElementChild = { innerHTML: '' }
    Object.defineProperty(e, 'checked', { get() { return this._checked }, set(v) {
        if (v && this.group) for (const other of radios[this.group]) other._checked = false
        this._checked = !!v } })
    return e
}
for (const tag of html.match(/<(input|select|fieldset|button)\b[^>]*>/g)) {
    const attr = (n) => (tag.match(new RegExp('\\s' + n + '="([^"]*)"')) || [])[1]
    const id = attr('id'); if (!id) continue
    const e = els[id] = element(id)
    e.value = attr('value') ?? ''; e.name = attr('name')
    if (attr('type') === 'radio') { e.group = attr('name'); (radios[e.group] ||= []).push(e) }
    if (/\schecked[\s/>]/.test(tag)) e.checked = true
}
const document = { getElementById: (id) => els[id] ||= element(id), getElementsByTagName: (t) =>
    Object.values(els).filter((e) => new RegExp('<' + t + '\\b[^>]*id="' + e.id + '"').test(html)), title: '' }

const sandbox = { document, console: { log() {} }, performance, Math, window: {}, alerts: [], saved: null,
    Plotly: { newPlot() {}, redraw() {}, purge() {}, relayout() {} },
    Blob: class { constructor(parts) { this.text = parts.join('') } }, saveAs: (blob) => { sandbox.saved = blob.text } }
sandbox.alert = (m) => sandbox.alerts.push(String(m))
vm.createContext(sandbox)
const run = (code, name) => vm.runInContext(code, sandbox, { filename: name })

async function main() {
    globalThis.self = { addEventListener() {}, postMessage() {} }
    const tmp = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'oracle-')), 'parser.mjs')
    fs.writeFileSync(tmp, rd('modules/JsDataflashParser/parser.js'))
    const quiet = console.log; console.log = () => {}
    sandbox.DataflashParser = (await import(pathToFileURL(tmp))).default
    sandbox.FFTJS = require(path.resolve(root, 'modules/fft.js/lib/fft.js'))
    for (const f of ['Array_Math', 'Param_Helpers', 'ParameterMetadata', 'fft', 'LogHelpers', 'DecodeDevID']) run(rd(`Libraries/${f}.js`), f)
    run('function set_bitmask_size(){}; function open_in_update(){}; function link_plot_axis_range(){}; function link_plot_reset(){}; function plot_default_color(){return ""}; function loading_call(f){f()}', 'stubs')
    let main_js = rd('FilterReview/FilterReview.js')
    const imp = /const import_done = import\([^\n]*\n/
    if (!imp.test(main_js)) throw new Error('official script changed: parser import not found')
    run(main_js.replace(imp, 'const import_done = Promise.resolve()\n'), 'FilterReview.js')
    for (const f of ['Atmosphere_model', 'BaseClass', 'Static', 'Throttle', 'RPM', 'ESC', 'FFT', 'Logged']) run(rd(`FilterReview/tracking/${f}.js`), f)

    const cfg = Object.fromEntries(fs.readFileSync(path.join(caseDir, 'config.tsv'), 'utf8').split('\n').filter(Boolean).map((l) => l.split('\t')))
    run('setup_plots()', 'setup')
    const buf = fs.readFileSync(path.join(caseDir, 'log.bin'))
    sandbox.buf = buf.buffer.slice(buf.byteOffset, buf.byteOffset + buf.byteLength)
    if (cfg.window) els.FFTWindow_size.value = cfg.window
    await run('load(buf)', 'load')
    console.log = quiet

    const out = []
    const put = (k, a) => out.push(k + '\t' + Array.from(a, (v) => (v === undefined || v === null) ? 'NaN' : String(v)).join(' '))
    put('default.range', [els.TimeStart.value, els.TimeEnd.value])
    if (run('Gyro_batch == null || Gyro_batch.start_time == undefined', 'x')) { put('nodata', [1]); fs.writeFileSync(path.join(caseDir, 'expected.tsv'), out.join('\n') + '\n'); return }
    if (cfg.start) els.TimeStart.value = cfg.start
    if (cfg.end) els.TimeEnd.value = cfg.end
    if (cfg.perBatch) els.FFTWindow_per_batch.value = cfg.perBatch
    if (cfg.alias) els['Aliasing_' + cfg.alias].checked = true
    put('version', [run('get_filter_version()', 'v')])

    for (const scale of ['Linear', 'Log', 'PSD']) {
        els['Scale' + scale].checked = true
        run('clear_calculation(); re_calc()', 'calc')
        const G = run('Gyro_batch', 'g')
        for (let i = 0; i < G.length; i++) {
            const g = G[i]; if (g == null || g.FFT == null || g.FFT.x.length == 0) continue
            const key = `g${g.sensor_num}.${g.post_filter ? 'post' : 'pre'}`
            for (const [n, plot] of [['meas', g.post_filter ? 1 : 0], ['est', 2]]) {
                if (n === 'est' && g.FFT.H == null) continue
                for (let a = 0; a < 3; a++) {
                    const d = run('fft_plot', 'p').data[run(`get_FFT_data_index(${g.sensor_num},${plot},${a})`, 'i')]
                    if (d.y) put(`${key}.${n}.${scale}.${a}`, d.y)
                    if (d.x && a === 0 && n === 'meas') put(`${key}.freq.${scale}`, d.x)
                }
            }
            if (scale === 'Linear') {
                put(`${key}.time`, g.FFT.time); put(`${key}.info`, [g.FFT.average_sample_rate, g.FFT.window_size])
                if (g.FFT.H) for (const w of [0, g.FFT.H.length >> 1, g.FFT.H.length - 1]) { put(`${key}.H.${w}.re`, g.FFT.H[w][0]); put(`${key}.H.${w}.im`, g.FFT.H[w][1]) }
            }
        }
        // Frequency response of every gyro that has one, thinned to keep the file small
        for (let inst = 0; inst < 3; inst++) {
            if (els['BodeGyroInst' + inst].disabled && !G.some((g) => g && g.sensor_num === inst)) continue
            els['BodeGyroInst' + inst].checked = true
            run('Bode.data[2].y = null; redraw_post_estimate_and_bode()', 'b')
            const B = run('Bode', 'bode')
            if (!B.data[2].y) continue
            const thin = (a) => a.filter((_, i) => i % 97 === 0)
            put(`bode${inst}.${scale}.amp`, thin(B.data[2].y)); put(`bode${inst}.${scale}.phase`, thin(B.data[3].y))
            put(`bode${inst}.${scale}.ampRange`, thin(B.data[0].y)); put(`bode${inst}.${scale}.phaseRange`, thin(B.data[1].y))
        }
        // Spectrogram: primary gyro, pre if present, X axis, measured and estimated
        for (const est of [false, true]) {
            els.SpecGyroEstPost.checked = false
            els['SpecGyro' + (G.have_pre ? 'Pre' : 'Post')].checked = true
            if (est) { if (!G.have_pre) continue; els.SpecGyroEstPost.checked = true }
            run('redraw_Spectrogram()', 's')
            const Z = run('Spectrogram', 'sp').data[0]
            const tag = `spec.${est ? 'est' : 'meas'}.${scale}`
            put(tag + '.t', Z.x)
            for (const w of [0, Z.z.length >> 1, Z.z.length - 1]) put(`${tag}.${w}`, Z.z[w])
        }
    }
    const shapes = run('fft_plot.layout.shapes', 'sh')
    for (let n = 0; n < 4; n++) els['Notch' + (n + 1) + 'Show'].checked = true
    run('redraw()', 'r')
    for (let n = 0; n < 4; n++) for (let h = 0; h < 16; h++) {
        const line = shapes[n * 32 + h * 2], range = shapes[n * 32 + h * 2 + 1]
        if (line.visible) put(`notch${n}.${h + 1}`, [line.x0, range.x0, range.x1])
    }
    run('update_usable_data()', 'u')
    for (let i = 0; i < 3; i++) if (els[`Gyro${i}_usable`]?.textContent) put(`usable${i}`, [parseInt(els[`Gyro${i}_usable`].textContent.match(/\d+/)[0])])
    run('save_parameters()', 'save')
    for (const line of sandbox.saved.split('\n').filter(Boolean)) { const [k, v] = line.split(','); put('param.' + k, [v]) }
    out.push('alerts\t' + sandbox.alerts.join(' | '))
    fs.writeFileSync(path.join(caseDir, 'expected.tsv'), out.join('\n') + '\n')
}
main().catch((e) => { console.error(e); process.exit(1) })
