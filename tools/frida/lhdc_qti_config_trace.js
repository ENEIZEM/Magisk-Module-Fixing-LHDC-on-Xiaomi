/*
 * Read-only QTI LHDC V5 configuration tracer for the verified Redmi Note 12 Pro 4G build.
 * Hooks internal libbluetooth_qti.so offsets identified in qti64_current.so.
 * Does not modify arguments, return values, memory, or library files.
 *
 * Build-specific offsets: verify the target library SHA-256 before use.
 */
'use strict';

const TARGET = 'libbluetooth_qti.so';
let installed = false;
let listeners = [];
const counts = Object.create(null);

function log(message) {
  console.log('[LHDC-QTI-CONFIG] ' + message);
}

function hex(value) {
  try { return '0x' + value.toString(16); }
  catch (_) { return String(value); }
}

function asU32(value) {
  try { return value.toUInt32(); } catch (_) { return 0xffffffff; }
}

function readU32(address) {
  try { return address.readU32(); }
  catch (e) { return 'unreadable(' + e + ')'; }
}

function readU64(address) {
  try { return address.readU64().toString(); }
  catch (e) { return 'unreadable(' + e + ')'; }
}

function readBytes(address, count) {
  try {
    if (address.isNull()) return 'NULL';
    const out = [];
    for (let i = 0; i < count; i++) {
      out.push(('0' + address.add(i).readU8().toString(16)).slice(-2));
    }
    return out.join(' ');
  } catch (e) {
    return 'unreadable(' + e + ')';
  }
}

function callerStack(context) {
  try {
    return Thread.backtrace(context, Backtracer.ACCURATE)
      .slice(0, 7)
      .map(address => {
        const owner = Process.findModuleByAddress(address);
        return owner ? owner.name + '+0x' + address.sub(owner.base).toString(16) : address.toString();
      })
      .join(' <- ');
  } catch (e) {
    return 'backtrace unavailable(' + e + ')';
  }
}

function attach(module, offset, label, callbacks) {
  const address = module.base.add(offset);
  listeners.push(Interceptor.attach(address, callbacks));
  log('HOOKED ' + label + ' @ ' + address + ' (+' + hex(offset) + ')');
}

function install(module) {
  if (installed || module === null || module.name !== TARGET) return;
  installed = true;

  log('MODULE ' + module.name + ' base=' + module.base
    + ' size=0x' + module.size.toString(16)
    + ' pid=' + Process.id + ' arch=' + Process.arch);

  // The virtual/config callback called from libbluetooth_qti.so+0x469c9c.
  attach(module, 0x49277c, 'QTI_CONFIG_CALLBACK_ENTRY', {
    onEnter(args) {
      counts.callback = (counts.callback || 0) + 1;
      const p = args[1];
      log('CONFIG_CALLBACK #' + counts.callback
        + ' this=' + args[0]
        + ' configPtr=' + p
        + ' configBytes[0..7]=' + readBytes(p, 8)
        + ' extraPtrs=' + args[2] + ',' + args[3] + ',' + args[4]
        + ' caller=' + callerStack(this.context));
    }
  });

  // +0x4927d0 calls this parser with the 16-bit value read from configPtr+2.
  attach(module, 0x491c00, 'QTI_CONFIG_PARSER_ENTRY', {
    onEnter(args) {
      counts.parser = (counts.parser || 0) + 1;
      const firstArg = asU32(args[0]);
      log('CONFIG_PARSER #' + counts.parser
        + ' firstArg=' + firstArg + ' (' + hex(firstArg) + ')'
        + ' object=' + args[1]
        + ' arg2=' + args[2] + ' arg3=' + args[3] + ' arg4=' + args[4]
        + ' caller=' + callerStack(this.context));
    }
  });

  // Read the parser's stack value immediately before it masks/tests the 0x8000 marker.
  attach(module, 0x491e68, 'QTI_BITRATE_CONFIG_WORD_READ', {
    onEnter() {
      const slot = this.context.sp.add(0x58);
      log('BITRATE_CONFIG_WORD [sp+0x58]=' + readU64(slot)
        + ' x8(before ldr)=' + this.context.x8);
    }
  });

  // The lookup table at +0xb773c maps values 0..7 to themselves (and 8 to 9).
  attach(module, 0x491e8c, 'QTI_BITRATE_INDEX_LOOKUP', {
    onEnter() {
      const index = asU32(this.context.x8);
      const table = this.context.x21;
      const mapped = index < 16 ? readU32(table.add(index * 4)) : 'out-of-range';
      log('BITRATE_INDEX_LOOKUP index=' + index
        + ' table=' + table + ' mapped=' + mapped);
    }
  });

  // This point is immediately after the parser writes global target index +0x6a8274.
  attach(module, 0x49202c, 'QTI_TARGET_INDEX_AFTER_STORE', {
    onEnter() {
      const state = module.base.add(0x6a8258);
      log('QTI_RATE_STATE target=' + readU32(state.add(0x1c))
        + ' max=' + readU32(state.add(0x24))
        + ' min=' + readU32(state.add(0x28)));
    }
  });

  log('Read-only hooks installed; no arguments or return values are changed.');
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
