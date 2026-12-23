/*
 * Read-only LHDC V5 native bitrate tracer.
 * Hooks exported encoder entry points directly. No arguments, return values,
 * memory, or library files are modified.
 */
'use strict';

const TARGET = 'liblhdcv5BT_enc.so';
let installed = false;
let listeners = [];
const counts = Object.create(null);

function log(message) {
  console.log('[LHDC-V5-TRACE] ' + message);
}

function rateHint(index) {
  // Build-specific 48 kHz backend lookup observations.
  const table = {
    3: 'LOW3 / 256 kbit/s',
    4: 'LOW4 / 320 kbit/s',
    7: 'lookup index 7 / 900 kbit/s'
  };
  return table[index] || 'index not annotated';
}

function moduleOffset(address) {
  const owner = Process.findModuleByAddress(address);
  if (owner === null) return address.toString();
  return owner.name + '+0x' + address.sub(owner.base).toString(16);
}

function callerStack(context) {
  try {
    return Thread.backtrace(context, Backtracer.ACCURATE)
      .slice(0, 10)
      .map(moduleOffset)
      .join(' <- ');
  } catch (e) {
    return 'backtrace unavailable: ' + e;
  }
}

function toU32(value) {
  try { return value.toUInt32(); } catch (_) { return -1; }
}

function readU32(pointerValue) {
  try {
    if (pointerValue.isNull()) return 'NULL';
    return pointerValue.readU32();
  } catch (e) {
    return 'unreadable(' + e + ')';
  }
}

function resolveExport(module, name) {
  try {
    if (typeof module.findExportByName === 'function') {
      return module.findExportByName(name);
    }
    return module.getExportByName(name);
  } catch (_) {
    return null;
  }
}

function hookSetter(module, symbol, label) {
  const address = resolveExport(module, symbol);
  if (address === null) {
    log('EXPORT NOT FOUND: ' + symbol);
    return;
  }
  listeners.push(Interceptor.attach(address, {
    onEnter(args) {
      this.handle = args[0].toString();
      this.index = toU32(args[1]);
      counts[symbol] = (counts[symbol] || 0) + 1;
      log(label + ' ENTER handle=' + this.handle
        + ' arg1=' + this.index + ' (' + rateHint(this.index) + ')'
        + ' caller=' + callerStack(this.context));
    },
    onLeave(retval) {
      log(label + ' LEAVE handle=' + this.handle
        + ' status=' + retval.toInt32());
    }
  }));
  log('HOOKED ' + symbol + ' @ ' + address);
}

function hookGetter(module) {
  const symbol = 'lhdcv5BT_get_bitrate';
  const address = resolveExport(module, symbol);
  if (address === null) {
    log('EXPORT NOT FOUND: ' + symbol);
    return;
  }
  listeners.push(Interceptor.attach(address, {
    onEnter(args) {
      this.handle = args[0].toString();
      this.outPtr = args[1];
      this.outBefore = readU32(this.outPtr);
      counts[symbol] = (counts[symbol] || 0) + 1;
      log('GET_BITRATE ENTER handle=' + this.handle
        + ' outPtr=' + this.outPtr + ' before=' + this.outBefore
        + ' caller=' + callerStack(this.context));
    },
    onLeave(retval) {
      log('GET_BITRATE LEAVE handle=' + this.handle
        + ' status=' + retval.toInt32()
        + ' bitrate_bps=' + readU32(this.outPtr));
    }
  }));
  log('HOOKED ' + symbol + ' @ ' + address);
}

function hookAdjust(module) {
  const symbol = 'lhdcv5BT_adjust_bitrate';
  const address = resolveExport(module, symbol);
  if (address === null) {
    log('EXPORT NOT FOUND: ' + symbol);
    return;
  }
  listeners.push(Interceptor.attach(address, {
    onEnter(args) {
      this.handle = args[0].toString();
      this.queueLen = toU32(args[1]);
      counts[symbol] = (counts[symbol] || 0) + 1;
      const n = counts[symbol];
      if (n <= 20 || n % 100 === 0) {
        log('ADJUST_BITRATE #' + n + ' handle=' + this.handle
          + ' queueLen=' + this.queueLen
          + ' caller=' + callerStack(this.context));
      }
    },
    onLeave(retval) {
      const n = counts[symbol] || 0;
      if (n <= 20 || n % 100 === 0) {
        log('ADJUST_BITRATE LEAVE #' + n
          + ' status=' + retval.toInt32());
      }
    }
  }));
  log('HOOKED ' + symbol + ' @ ' + address);
}

function install(module) {
  if (installed || module === null || module.name !== TARGET) return;
  installed = true;
  log('MODULE ' + module.name + ' base=' + module.base
    + ' size=0x' + module.size.toString(16)
    + ' pid=' + Process.id + ' arch=' + Process.arch);

  hookSetter(module, 'lhdcv5BT_set_bitrate', 'SET_BITRATE');
  hookSetter(module, 'lhdcv5BT_set_max_bitrate', 'SET_MAX_BITRATE');
  hookSetter(module, 'lhdcv5BT_set_min_bitrate', 'SET_MIN_BITRATE');
  hookGetter(module);
  hookAdjust(module);
  log('Tracing is observational only; no arguments or return values are changed.');
}

log('START pid=' + Process.id + ' arch=' + Process.arch);
const current = Process.findModuleByName(TARGET);
if (current !== null) install(current);

Process.attachModuleObserver({
  onAdded(module) {
    if (module.name === TARGET) install(module);
  },
  onRemoved(module) {
    if (module.name === TARGET) {
      for (const listener of listeners) {
        try { listener.detach(); } catch (_) {}
      }
      listeners = [];
      installed = false;
      log('MODULE REMOVED: ' + TARGET);
    }
  }
});
