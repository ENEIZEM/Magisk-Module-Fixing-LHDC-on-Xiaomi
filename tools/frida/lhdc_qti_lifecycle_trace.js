/*
 * Read-only QTI LHDC config object lifecycle tracer.
 * Exact offsets are for the verified libbluetooth_qti.so build:
 * SHA-256 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14
 *
 * Hooks the constructor (+0x4691d4), the config-copy setter (+0x469660),
 * the raw config getter (+0x46c2e0), and the parser callback (+0x49277c).
 * Logs vtable identity and codecSpecific1 before/after copying.
 *
 * Observational only: no arguments, return values, memory, or library files
 * are modified.
 */
'use strict';

const TARGET = 'libbluetooth_qti.so';
let installed = false;
let listeners = [];
let ctorCount = 0;
let setterCount = 0;
let getterCount = 0;
let callbackCount = 0;

function log(s) {
  console.log('[LHDC-QTI-LIFECYCLE] ' + s);
}

function u32(p) {
  try {
    const n = p.readU32();
    return '0x' + n.toString(16) + ' (' + n + ')';
  } catch (e) {
    return 'unreadable(' + e + ')';
  }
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

function ownerOffset(address) {
  try {
    const m = Process.findModuleByAddress(address);
    return m ? m.name + '+0x' + address.sub(m.base).toString(16) : address.toString();
  } catch (_) {
    return address.toString();
  }
}

function vtableInfo(object) {
  try {
    const vptr = object.readPointer();
    const out = ['vptr=' + vptr + ' (' + ownerOffset(vptr) + ')'];
    for (let i = 0; i < 12; i++) {
      const fn = vptr.add(i * Process.pointerSize).readPointer();
      out.push('slot' + i + '=' + ownerOffset(fn));
    }
    return out.join(' ');
  } catch (e) {
    return 'vtable unreadable(' + e + ')';
  }
}

function callerStack(context) {
  try {
    return Thread.backtrace(context, Backtracer.ACCURATE)
      .slice(0, 7)
      .map(ownerOffset)
      .join(' <- ');
  } catch (e) {
    return 'backtrace unavailable(' + e + ')';
  }
}

function hook(module, offset, name, callbacks) {
  const address = module.base.add(offset);
  try {
    const listener = Interceptor.attach(address, callbacks);
    listeners.push(listener);
    log('HOOKED ' + name + ' @ ' + address + ' (+0x' + offset.toString(16) + ')');
  } catch (e) {
    log('HOOK FAILED ' + name + ' @ ' + address + ': ' + e);
  }
}

function install(module) {
  if (installed || !module || module.name !== TARGET) return;
  installed = true;
  log('MODULE ' + module.name + ' base=' + module.base +
      ' size=0x' + module.size.toString(16) +
      ' pid=' + Process.id + ' arch=' + Process.arch);

  // Constructor: initializes the first codec config at object+0xb0.
  hook(module, 0x4691d4, 'CONFIG_OBJECT_CONSTRUCTOR', {
    onEnter(args) {
      this.object = args[0];
      this.codecType = args[1].toInt32();
      this.configName = args[2];
      this.initialArg = args[3].toInt32();
      ctorCount++;
      if (ctorCount <= 12) {
        log('CTOR ENTER #' + ctorCount +
            ' object=' + this.object +
            ' codecType=' + this.codecType +
            ' arg3=' + this.initialArg +
            ' namePtr=' + this.configName +
            ' caller=' + callerStack(this.context));
      }
    },
    onLeave(retval) {
      if (ctorCount <= 12) {
        log('CTOR LEAVE #' + ctorCount +
            ' object=' + this.object +
            ' config1(object+0xc8)=' + u32(this.object.add(0xc8)) +
            ' configBytes=' + bytes(this.object.add(0xb0), 64) +
            ' ' + vtableInfo(this.object));
      }
    }
  });

  // Setter from vtable: if flags bit 0 is set, copy 64 bytes x1 -> x0+0xb0.
  hook(module, 0x469660, 'CONFIG_COPY_SETTER', {
    onEnter(args) {
      this.object = args[0];
      this.input = args[1];
      this.flags = args[2].toUInt32();
      setterCount++;
      log('SETTER ENTER #' + setterCount +
          ' object=' + this.object +
          ' flags=' + this.flags +
          ' copy_enabled=' + ((this.flags & 1) !== 0) +
          ' incoming(input+0x18)=' + u32(this.input.add(0x18)) +
          ' current(object+0xc8)=' + u32(this.object.add(0xc8)) +
          ' inputBytes=' + bytes(this.input, 64) +
          ' ' + vtableInfo(this.object) +
          ' caller=' + callerStack(this.context));
    },
    onLeave(retval) {
      log('SETTER LEAVE #' + setterCount +
          ' retval=' + retval.toInt32() +
          ' stored(object+0xc8)=' + u32(this.object.add(0xc8)) +
          ' storedBytes=' + bytes(this.object.add(0xb0), 64));
    }
  });

  // Getter: logs the currently stored config and actual object vtable.
  hook(module, 0x46c2e0, 'RAW_CONFIG_GETTER', {
    onEnter(args) {
      this.object = args[0];
      this.out = this.context.x8;
      getterCount++;
      if (getterCount <= 20 || getterCount % 100 === 0) {
        log('GETTER ENTER #' + getterCount +
            ' object=' + this.object +
            ' stored(object+0xc8)=' + u32(this.object.add(0xc8)) +
            ' storedBytes=' + bytes(this.object.add(0xb0), 64) +
            ' out=' + this.out +
            ' ' + vtableInfo(this.object) +
            ' caller=' + callerStack(this.context));
      }
    },
    onLeave(retval) {
      if (getterCount <= 20 || getterCount % 100 === 0) {
        log('GETTER LEAVE #' + getterCount +
            ' retval=' + retval.toInt32() +
            ' outputCodecSpecific1=' + u32(this.out.add(0x18)));
      }
    }
  });

  // Callback: log the config object and the incoming QTI key/header.
  hook(module, 0x49277c, 'CONFIG_PARSER_CALLBACK', {
    onEnter(args) {
      callbackCount++;
      if (callbackCount <= 20) {
        log('CALLBACK #' + callbackCount +
            ' object=' + args[0] +
            ' codecSpecific1=' + u32(args[0].add(0xc8)) +
            ' header=' + bytes(args[1], 8) +
            ' ' + vtableInfo(args[0]) +
            ' caller=' + callerStack(this.context));
      }
    }
  });

  log('Read-only hooks installed.');
}

log('START pid=' + Process.id + ' arch=' + Process.arch);
const current = Process.findModuleByName(TARGET);
if (current) install(current);
else log('MODULE NOT YET LOADED; waiting for observer');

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
      log('MODULE REMOVED');
    }
  }
});
