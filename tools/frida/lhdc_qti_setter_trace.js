/*
 * Read-only QTI A2DP codec-config setter tracer.
 * Exact offsets are for the verified libbluetooth_qti.so build:
 * SHA-256 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14
 *
 * Hooks the virtual config-copy method at +0x469660 and the LHDC parser callback
 * at +0x49277c. It logs the incoming 64-byte config, current and resulting
 * codecSpecific1 (object+0xc8), vtable pointer, and callers.
 *
 * Observational only: no arguments, return values, memory, or library files
 * are modified.
 */
'use strict';

const TARGET = 'libbluetooth_qti.so';
let installed = false;
let listeners = [];
let setterCount = 0;
let callbackCount = 0;

function log(message) {
  console.log('[LHDC-QTI-SETTER] ' + message);
}

function u32(p) {
  try { return p.readU32(); } catch (_) { return 'unreadable'; }
}

function u64(p) {
  try { return p.readU64().toString(); } catch (_) { return 'unreadable'; }
}

function ptr(p) {
  try { return p.readPointer().toString(); } catch (_) { return 'unreadable'; }
}

function bytes(p, count) {
  try {
    if (p.isNull()) return 'NULL';
    const out = [];
    for (let i = 0; i < count; i++) {
      out.push(('0' + p.add(i).readU8().toString(16)).slice(-2));
    }
    return out.join(' ');
  } catch (e) {
    return 'unreadable(' + e + ')';
  }
}

function words(p, count) {
  try {
    if (p.isNull()) return 'NULL';
    const out = [];
    for (let i = 0; i < count; i++) {
      out.push('+' + (i * 8).toString(16) + '=' + u64(p.add(i * 8)));
    }
    return out.join(' ');
  } catch (e) {
    return 'unreadable(' + e + ')';
  }
}

function callerStack(context) {
  try {
    return Thread.backtrace(context, Backtracer.ACCURATE)
      .slice(0, 8)
      .map(address => {
        const owner = Process.findModuleByAddress(address);
        return owner
          ? owner.name + '+0x' + address.sub(owner.base).toString(16)
          : address.toString();
      })
      .join(' <- ');
  } catch (e) {
    return 'backtrace unavailable(' + e + ')';
  }
}

function attach(module, offset, label, callbacks) {
  const address = module.base.add(offset);
  listeners.push(Interceptor.attach(address, callbacks));
  log('HOOKED ' + label + ' @ ' + address
    + ' (+' + '0x' + offset.toString(16) + ')');
}

function install(module) {
  if (installed || module === null || module.name !== TARGET) return;
  installed = true;

  log('MODULE ' + module.name + ' base=' + module.base
    + ' size=0x' + module.size.toString(16)
    + ' pid=' + Process.id + ' arch=' + Process.arch);

  // Vtable method used by the CodecConfig object constructed with vtable
  // address point +0x65c3a0. It copies x1[0..0x3f] to this+0xb0 when x2 bit 0
  // is set. The codecSpecific1 word is input+0x18 / this+0xc8.
  attach(module, 0x469660, 'CODEC_CONFIG_COPY_SETTER', {
    onEnter(args) {
      this.object = args[0];
      this.input = args[1];
      this.flags = args[2].toUInt32();
      setterCount++;

      log('SETTER ENTER #' + setterCount
        + ' object=' + this.object
        + ' vptr=' + ptr(this.object)
        + ' flags=' + this.flags
        + ' copy_enabled=' + ((this.flags & 1) !== 0)
        + ' old_codecSpecific1(object+0xc8)=' + u64(this.object.add(0xc8))
        + ' input_codecSpecific1(input+0x18)=' + u64(this.input.add(0x18))
        + ' input_words=' + words(this.input, 8)
        + ' caller=' + callerStack(this.context));
    },
    onLeave(retval) {
      log('SETTER LEAVE #' + setterCount
        + ' retval=' + retval.toInt32()
        + ' new_codecSpecific1(object+0xc8)=' + u64(this.object.add(0xc8))
        + ' object_config_words=' + words(this.object.add(0xb0), 8));
    }
  });

  // Parser callback. args[0] is the config object whose codecSpecific1 is read
  // by the parser; args[1] points to the small key/header whose uint16 at +2
  // is 0x029b (667), not the bitrate itself.
  attach(module, 0x49277c, 'QTI_CONFIG_CALLBACK', {
    onEnter(args) {
      callbackCount++;
      this.object = args[0];
      this.header = args[1];

      log('CALLBACK #' + callbackCount
        + ' object=' + this.object
        + ' vptr=' + ptr(this.object)
        + ' object_codecSpecific1(+0xc8)=' + u64(this.object.add(0xc8))
        + ' config_header=' + bytes(this.header, 8)
        + ' header_u16_at_+2=' + u32(this.header.add(2))
        + ' object_config_words=' + words(this.object.add(0xb0), 8)
        + ' caller=' + callerStack(this.context));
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
