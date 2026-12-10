// Web Bluetooth connection to an FTMS treadmill.
// Emits: 'state' {state}, 'data' {...reading}, 'status' {...event}, 'range' {...}
import { UUID, OP, cmd, toHex, parseTreadmillData, parseSpeedRange, parseControlResponse, parseStatus, clampSpeed } from './parse.js';
import { RemoteWatch } from './remote.js';

const CMD_TIMEOUT = 3000;

// KingSmith's extra GATT services on the C2S (from the phone's GATT cache).
// Listen-only debug use: the web app never writes to them.
// See docs/private-channel.md.
export const KS = {
  service: '24e2521c-f63b-48ed-85be-c5330a00fdf7',  // "FTMS supplement"
  notify: '24e2521c-f63b-48ed-85be-c5330b00fdf7',   // replies + events (notify)
  vendor: '5833ff01-9b8b-5191-6142-22a4536ef123',   // unknown, probably chip vendor
  vendorNotify: '5833ff03-9b8b-5191-6142-22a4536ef123',
};
const DEVICE_INFO = { service: 0x180a, model: 0x2a24, firmware: 0x2a26, hardware: 0x2a27, software: 0x2a28 };
const BACKOFF = [1000, 2000, 4000, 8000, 15000];
/** Stop retrying this long after the link drops, unless the belt was moving. */
const GIVE_UP_MS = 60000;
const ACTIONS = { [OP.requestControl]: 'control', [OP.setSpeed]: 'speed', [OP.start]: 'start', [OP.stopPause]: 'stop', [OP.reset]: 'reset' };

export class Treadmill extends EventTarget {
  constructor(log) {
    super();
    this.log = log;
    this.device = null;
    this.state = 'disconnected';
    this.range = null;
    this.chars = {};
    this.pending = null; // { opcode, resolve, reject, timer }
    this.queue = Promise.resolve();
    this.wanted = false; // user wants to be connected (drives auto-reconnect)
    this.attempt = 0;
    this.lostAt = 0; // when the link dropped; 0 while connected
    this.beltMoving = () => false; // set by the app: keep retrying while the belt moves
    this.remote = new RemoteWatch(log); // remote presses vs OpenPad's own changes (fed by the app)
  }

  static get supported() { return !!globalThis.navigator?.bluetooth; }

  emit(type, detail) { this.dispatchEvent(new CustomEvent(type, { detail })); }

  setState(state) {
    if (state === this.state) return;
    this.state = state;
    this.log.add('ble.state', { state });
    this.emit('state', { state });
  }

  /** Must be called from a user gesture (shows the device picker). */
  async pick() {
    const device = await navigator.bluetooth.requestDevice({
      filters: [{ services: [UUID.service] }, { namePrefix: 'KS-' }],
      optionalServices: [UUID.service, KS.service, KS.vendor, DEVICE_INFO.service],
    });
    this.use(device);
    return this.connect();
  }

  /** Reconnect to a previously chosen device without the picker, if the browser allows it. */
  async restore() {
    if (!navigator.bluetooth.getDevices) return false;
    const devices = await navigator.bluetooth.getDevices().catch(() => []);
    if (!devices.length) return false;
    this.use(devices[0]);
    await this.connect().catch(() => {});
    return true;
  }

  use(device) {
    if (this.device === device) return;
    this.device = device;
    this.log.add('ble.device', { name: device.name || 'unknown' });
    device.addEventListener('gattserverdisconnected', () => this.onDisconnect());
  }

  async connect() {
    this.wanted = true;
    this.setState('connecting');
    try {
      const server = await this.device.gatt.connect();
      const svc = await server.getPrimaryService(UUID.service);
      const get = (u) => svc.getCharacteristic(u).catch(() => null);
      const [data, cp, status, range] = await Promise.all(
        [UUID.treadmillData, UUID.controlPoint, UUID.machineStatus, UUID.speedRange].map(get));
      if (!data || !cp) throw new Error('treadmill data/control point missing');
      this.chars = { data, cp, status };

      if (range) {
        this.range = parseSpeedRange(await range.readValue());
        if (this.range) { this.log.add('ble.range', this.range); this.emit('range', this.range); }
      }
      cp.addEventListener('characteristicvaluechanged', (e) => this.onResponse(e.target.value));
      data.addEventListener('characteristicvaluechanged', (e) => {
        const now = Date.now();
        if (!(now - (this.lastDataLog || 0) < 10_000)) { this.lastDataLog = now; this.log.add('ftms.data', { hex: toHex(e.target.value) }); }
        this.emit('data', parseTreadmillData(e.target.value));
      });
      status?.addEventListener('characteristicvaluechanged', (e) => this.onStatus(e.target.value));
      await cp.startNotifications();
      await data.startNotifications();
      await status?.startNotifications();

      this.attempt = 0;
      this.lostAt = 0;
      this.setState('connected');
      if (this.listenPrivate) this.startPrivateListen(server).catch((e) => this.log.add('ks.error', { msg: e.message }));
      await this.command(cmd.requestControl()).catch(() => {});
    } catch (err) {
      this.log.add('ble.error', { during: 'connect', msg: err.message || String(err) });
      // Not a treadmill / no FTMS: retrying won't help.
      if (/missing|No Services|not found/i.test(err.message)) this.wanted = false;
      if (this.device?.gatt.connected) this.device.gatt.disconnect(); // fires onDisconnect
      else this.onDisconnect();
      throw err;
    }
  }

  /**
   * Debug: passively record what the treadmill sends on KingSmith's private
   * channel, plus device info. Reads and subscribes only, never writes.
   */
  async startPrivateListen(server) {
    const dec = new TextDecoder();
    const info = await server.getPrimaryService(DEVICE_INFO.service).catch(() => null);
    for (const [name, uuid] of Object.entries(DEVICE_INFO)) {
      if (name === 'service' || !info) continue;
      const c = await info.getCharacteristic(uuid).catch(() => null);
      const v = c && await c.readValue().catch(() => null);
      if (v) this.log.add('dev.info', { field: name, text: dec.decode(v).replace(/[^ -~]/g, '') });
    }
    let n = 0;
    for (const [svcId, chId, tag] of [[KS.service, KS.notify, 'ks.rx'], [KS.vendor, KS.vendorNotify, 'ks.vendor.rx']]) {
      const svc = await server.getPrimaryService(svcId).catch(() => null);
      const ch = svc && await svc.getCharacteristic(chId).catch(() => null);
      if (!ch) { this.log.add('ks.unavailable', { which: tag }); continue; }
      let last = '', repeats = 0;
      ch.addEventListener('characteristicvaluechanged', (e) => {
        const hex = toHex(e.target.value);
        // Collapse identical consecutive packets so the 500-entry log isn't flooded.
        if (hex === last) { if (++repeats % 20) return; this.log.add(tag + '.repeat', { count: repeats }); return; }
        last = hex; repeats = 0;
        this.log.add(tag, { hex, len: e.target.value.byteLength });
        this.emit('private', { hex });
      });
      await ch.startNotifications().then(() => n++).catch((e) => this.log.add('ks.error', { which: tag, msg: e.message }));
    }
    if (!n) return;
    this.log.add('ks.listening');
  }

  disconnect() {
    this.wanted = false;
    clearTimeout(this.retryTimer);
    this.device?.gatt.connected ? this.device.gatt.disconnect() : this.setState('disconnected');
  }

  onDisconnect() {
    if (this.pending) { clearTimeout(this.pending.timer); this.pending.reject(new Error('disconnected')); this.pending = null; }
    this.chars = {};
    this.setState('disconnected');
    if (!this.wanted || !this.device) return;
    const now = Date.now();
    if (!this.lostAt) this.lostAt = now;
    if (!this.beltMoving() && now - this.lostAt >= GIVE_UP_MS) {
      this.wanted = false;
      this.log.add('ble.gaveup', { afterS: Math.floor((now - this.lostAt) / 1000), attempts: this.attempt });
      this.emit('gaveup', {});
      return;
    }
    const delay = BACKOFF[Math.min(this.attempt++, BACKOFF.length - 1)];
    this.log.add('ble.retry', { inMs: delay, attempt: this.attempt });
    clearTimeout(this.retryTimer);
    this.retryTimer = setTimeout(() => this.wanted && this.connect().catch(() => {}), delay);
  }

  onStatus(value) {
    const ev = parseStatus(value);
    this.log.add('ftms.status', { hex: toHex(value), type: ev.type });
    if (ev.type === 'controlLost') this.command(cmd.requestControl()).catch(() => {});
    this.emit('status', ev);
  }

  onResponse(value) {
    const res = parseControlResponse(value);
    this.log.add('ftms.rx', { hex: toHex(value), result: res?.text || 'unparsed' });
    const p = this.pending;
    if (!res || !p || res.opcode !== p.opcode) return;
    clearTimeout(p.timer);
    this.pending = null;
    res.ok ? p.resolve(res) : p.reject(Object.assign(new Error(res.text), { res }));
  }

  /**
   * Send a control-point command and wait for its response. Commands are
   * serialized, except `urgent` ones (STOP), which cancel whatever is waiting
   * and go out immediately.
   */
  command(bytes, { urgent = false } = {}) {
    if (urgent) {
      this.gen = (this.gen || 0) + 1; // drop everything still queued
      if (this.pending) {
        clearTimeout(this.pending.timer);
        this.pending.reject(new Error('superseded'));
        this.pending = null;
      }
    }
    const gen = this.gen || 0;
    const run = () => new Promise((resolve, reject) => {
      const cp = this.chars.cp;
      if (!cp) return reject(new Error('not connected'));
      if (!urgent && gen !== (this.gen || 0)) return reject(new Error('cancelled by stop'));
      const opcode = bytes[0];
      this.log.add('ftms.tx', { hex: toHex(bytes), action: ACTIONS[opcode] || 'other' });
      const timer = setTimeout(() => {
        this.pending = null;
        this.log.add('ftms.timeout', { action: ACTIONS[opcode] || 'other' });
        reject(new Error('no response'));
      }, CMD_TIMEOUT);
      this.pending = { opcode, resolve, reject, timer };
      cp.writeValueWithResponse(bytes).catch((err) => {
        clearTimeout(timer);
        this.pending = null;
        this.log.add('ble.error', { during: 'write', msg: err.message });
        reject(err);
      });
    });
    if (urgent) return run();
    const p = this.queue.then(run, run);
    this.queue = p.catch(() => {});
    return p;
  }

  start() { return this.command(cmd.start()); }

  /**
   * Stop the belt, trying every way FTMS allows until one is accepted.
   * The C2S always refuses stop (08 01) with "not permitted", even with
   * control, but accepts pause (08 02) and the belt halts. So pause goes
   * first; the others remain as fallbacks for other firmware.
   * Resolves with the method that worked; rejects only if all failed.
   */
  async stop() {
    const attempts = [
      ['pause', () => this.command(cmd.pause(), { urgent: true })],
      ['stop', () => this.command(cmd.stop(), { urgent: true })],
      ['control+pause', async () => { await this.command(cmd.requestControl(), { urgent: true }); return this.command(cmd.pause(), { urgent: true }); }],
      ['control+stop', async () => { await this.command(cmd.requestControl(), { urgent: true }); return this.command(cmd.stop(), { urgent: true }); }],
      ['bare-stop', () => this.command(Uint8Array.of(0x08), { urgent: true })],
    ];
    let last;
    for (const [method, run] of attempts) {
      try {
        await run();
        this.log.add('stop.ok', { method });
        return method;
      } catch (e) {
        last = e;
        this.log.add('stop.fail', { method, msg: e.message });
      }
    }
    throw last || new Error('stop failed');
  }
  setSpeed(kmh) {
    const v = clampSpeed(kmh, this.range);
    this.remote.sent(v);
    return this.command(cmd.setSpeed(v, this.range)).catch((e) => { this.remote.failed(v); throw e; });
  }
}
