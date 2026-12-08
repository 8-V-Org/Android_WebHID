(function () {
  if (window.location && window.location.protocol !== "https:") return;
  if (window.__webhid_shim_loaded) return;
  window.__webhid_shim_loaded = true;
  try { console.info("[WebHID Shim] initialized on " + window.location.origin); } catch (_) {}

  let cbCounter = 0;
  const pending = new Map();
  const deviceCache = new Map();

  function b64ToUint8(b64) {
    const bin = atob(b64);
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }

  function bufferSourceToB64(data) {
    let bytes;
    if (data instanceof ArrayBuffer) {
      bytes = new Uint8Array(data);
    } else if (ArrayBuffer.isView(data)) {
      bytes = new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    } else {
      bytes = new Uint8Array(data);
    }
    let bin = "";
    for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    return btoa(bin);
  }

  function callNative(fnName, ...args) {
    return new Promise((resolve, reject) => {
      const id = "cb_" + (++cbCounter);
      pending.set(id, { resolve, reject });
      try {
        window.AndroidHID[fnName](id, ...args);
      } catch (err) {
        pending.delete(id);
        reject(err);
      }
    });
  }

  window.__webhid_resolve = function (id, result, error) {
    const entry = pending.get(id);
    if (!entry) return;
    pending.delete(id);
    if (error) entry.reject(new DOMException(error, "NetworkError"));
    else entry.resolve(result);
  };

  class PolyfillHIDDevice extends EventTarget {
    constructor(meta) {
      super();
      this._id = meta.id;
      this.vendorId = meta.vendorId;
      this.productId = meta.productId;
      this.productName = meta.productName || "";
      this.collections = meta.collections || [];
      this.opened = !!meta.opened;
      this._oninputreport = null;
    }

    get oninputreport() { return this._oninputreport; }
    set oninputreport(fn) {
      if (this._oninputreport) this.removeEventListener("inputreport", this._oninputreport);
      this._oninputreport = typeof fn === "function" ? fn : null;
      if (this._oninputreport) this.addEventListener("inputreport", this._oninputreport);
    }

    async open() {
      await callNative("openDevice", this._id);
      this.opened = true;
    }

    async close() {
      await callNative("closeDevice", this._id);
      this.opened = false;
    }

    async forget() {
      if (this.opened) await this.close();
      await callNative("forgetDevice", this._id);
    }

    async sendReport(reportId, data) {
      await callNative("sendReport", this._id, reportId | 0, bufferSourceToB64(data));
    }

    async sendFeatureReport(reportId, data) {
      await callNative("sendFeatureReport", this._id, reportId | 0, bufferSourceToB64(data));
    }

    async receiveFeatureReport(reportId) {
      const b64 = await callNative("receiveFeatureReport", this._id, reportId | 0);
      const bytes = b64ToUint8(b64);
      return new DataView(bytes.buffer);
    }
  }

  function wrapDevice(meta) {
    let dev = deviceCache.get(meta.id);
    if (!dev) {
      dev = new PolyfillHIDDevice(meta);
      deviceCache.set(meta.id, dev);
    } else {
      dev.opened = !!meta.opened;
      dev.collections = meta.collections || dev.collections;
    }
    return dev;
  }

  class PolyfillHID extends EventTarget {
    constructor() {
      super();
      this._onconnect = null;
      this._ondisconnect = null;
    }

    get onconnect() { return this._onconnect; }
    set onconnect(fn) {
      if (this._onconnect) this.removeEventListener("connect", this._onconnect);
      this._onconnect = typeof fn === "function" ? fn : null;
      if (this._onconnect) this.addEventListener("connect", this._onconnect);
    }

    get ondisconnect() { return this._ondisconnect; }
    set ondisconnect(fn) {
      if (this._ondisconnect) this.removeEventListener("disconnect", this._ondisconnect);
      this._ondisconnect = typeof fn === "function" ? fn : null;
      if (this._ondisconnect) this.addEventListener("disconnect", this._ondisconnect);
    }

    async getDevices() {
      const raw = JSON.parse(window.AndroidHID.getDevices());
      return raw.map(wrapDevice);
    }

    async requestDevice(options) {
      const raw = await callNative("requestDevice", JSON.stringify(options || {}));
      return raw.map(wrapDevice);
    }
  }

  const hidInstance = new PolyfillHID();

  window.__webhid_onInputReport = function (evt) {
    const dev = deviceCache.get(evt.id);
    if (!dev) return;
    const bytes = b64ToUint8(evt.data);
    const e = new Event("inputreport");
    e.device = dev;
    e.reportId = evt.reportId;
    e.data = new DataView(bytes.buffer);
    dev.dispatchEvent(e);
  };

  window.__webhid_onConnect = function (meta) {
    const dev = wrapDevice(meta);
    const e = new Event("connect");
    e.device = dev;
    hidInstance.dispatchEvent(e);
  };

  window.__webhid_onDisconnect = function (evt) {
    const dev = deviceCache.get(evt.id);
    if (!dev) return;
    dev.opened = false;
    const e = new Event("disconnect");
    e.device = dev;
    hidInstance.dispatchEvent(e);
  };

  Object.defineProperty(navigator, "hid", {
    value: hidInstance,
    configurable: false,
    enumerable: true
  });
})();
