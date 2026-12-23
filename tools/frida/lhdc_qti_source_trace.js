/*
 * Read-only QTI LHDC configuration-source tracer for the verified build.
 * libbluetooth_qti.so SHA-256:
 * 6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14
 *
 * Hooks the two object getter routines directly used by QTI parser +0x491c00,
 * plus the post-fetch point and parser's bitrate-word read.
 * No arguments, return values, memory, or library files are modified.
 */
'use strict';

const TARGET = 'libbluetooth_qti.so';
let installed = false;
let listeners = [];
let counts = Object.create(null);

function log(s) { console.log('[LHDC-QTI-SOURCE] ' + s); }

function u32(p) {
  try { return '0x' + p.readU32().toString(16) + ' (' + p.readU32() + ')'; }
  catch (e) { return 'unreadable(' + e + ')'; }
}

function bytes(p, n) {
  try {
    if (p.isNull()) return 'NULL';
    const a = [];
    for (let i = 0; i < n; i++) {
      a.push(('0' + p.add(i).readU8().toString(16)).slice(-2));
    }
    return a.join(' ');
  } catch (e) { return 'unreadable(' + e + ')'; }
}

function callerStack(context) {
  try {
    return Thread.backtrace(context, Backtracer.ACCURATE)
      .slice(0, 7)
      .map(a => {
        const m = Process.findModuleByAddress(a);
        return m ? m.name + '+0x' + a.sub(m.base).toString(16) : a.toString();
      }).join(' <- ');
  } catch (e) { return 'unavailable(' + e + ')'; }
}

function hook(module, off, name, callbacks) {
  const address = module.base.add(off);
  listeners.push(Interceptor.attach(address, callbacks));
  log('HOOKED ' + name + ' @ ' + address + ' (+0x' + off.toString(16) + ')');
}

function install(module) {
  if (installed || !module || module.name !== TARGET) return;
  installed = true;
  log('MODULE ' + module.name + ' base=' + module.base +
      ' size=0x' + module.size.toString(16) +
      ' pid=' + Process.id + ' arch=' + Process.arch);

  // Called directly by parser +0x491c00:
  // x0=codec-config object, x1=output buffer.
  hook(module, 0x46c20c, 'CONFIG_VARIANT_GETTER', {
    onEnter(args) {
      this.obj = args[0];
      this.out = args[1];
      counts.variant = (counts.variant || 0) + 1;
      log('VARIANT_GETTER ENTER #' + counts.variant +
          ' object=' + this.obj +
          ' stateByte(object+0xa)=' + this.obj.add(0xa).readU8() +
          ' object+8=' + this.obj.add(8).readPointer() +
          ' out=' + this.out +
          ' caller=' + callerStack(this.context));
    },
    onLeave(retval) {
      log('VARIANT_GETTER LEAVE #' + counts.variant +
          ' retval=' + retval.toInt32() +
          ' out[0..47]=' + bytes(this.out, 48));
    }
  });

  // Called directly by parser +0x491c00:
  // x0=codec-config object, x8=64-byte output buffer.
  hook(module, 0x46c2e0, 'RAW_CODEC_CONFIG_GETTER', {
    onEnter(args) {
      this.obj = args[0];
      this.out = this.context.x8;
      counts.raw = (counts.raw || 0) + 1;
      log('RAW_GETTER ENTER #' + counts.raw +
          ' object=' + this.obj +
          ' storedConfig(object+0xb0)[0..63]=' + bytes(this.obj.add(0xb0), 64) +
          ' out=' + this.out +
          ' caller=' + callerStack(this.context));
    },
    onLeave(retval) {
      log('RAW_GETTER LEAVE #' + counts.raw +
          ' out[0..63]=' + bytes(this.out, 64) +
          ' bitrateWord(out+0x18)=' + u32(this.out.add(0x18)));
    }
  });

  // Parser +0x491c00 has now fetched both structures and calls its merge/check helper.
  hook(module, 0x491cf4, 'AFTER_CONFIG_FETCH', {
    onEnter() {
      const sp = this.context.sp;
      log('AFTER_FETCH stack=' + sp +
          ' variantBuffer(sp+0x90)[0..47]=' + bytes(sp.add(0x90), 48) +
          ' rawBuffer(sp+0x40)[0..63]=' + bytes(sp.add(0x40), 64) +
          ' rawBitrateWord(sp+0x58)=' + u32(sp.add(0x58)));
    }
  });

  // Immediately before parser checks marker 0x8000 and extracts the index.
  hook(module, 0x491e68, 'BITRATE_WORD_READ', {
    onEnter() {
      log('BITRATE_WORD sp=' + this.context.sp +
          ' word=' + u32(this.context.sp.add(0x58)));
    }
  });

  // After parser has committed the selected index into QTI globals.
  hook(module, 0x49202c, 'RATE_STATE', {
    onEnter() {
      const s = module.base.add(0x6a8258);
      log('RATE_STATE target=' + u32(s.add(0x1c)) +
          ' max=' + u32(s.add(0x24)) +
          ' min=' + u32(s.add(0x28)));
    }
  });

  log('Read-only hooks installed.');
}

log('START pid=' + Process.id + ' arch=' + Process.arch);
const current = Process.findModuleByName(TARGET);
if (current) install(current);
else log('MODULE NOT YET LOADED; waiting for module observer');

Process.attachModuleObserver({
  onAdded(module) { if (module.name === TARGET) install(module); },
  onRemoved(module) {
    if (module.name === TARGET) {
      for (const l of listeners) { try { l.detach(); } catch (_) {} }
      listeners = [];
      installed = false;
      log('MODULE REMOVED');
    }
  }
});
