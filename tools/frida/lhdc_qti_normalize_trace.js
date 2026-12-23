'use strict';

// Read-only instrumentation of the exact LHDC V5 config-normalization
// instructions identified in the verified libbluetooth_qti.so build.
// Does not modify target memory, arguments, registers, or return values.

const MODULE_NAME = 'libbluetooth_qti.so';
const OFFSETS = {
  USER_CONFIG_NORMALIZE_ENTRY: 0x4904d8,
  DEFAULT_8004_STORE: 0x490508,
  CLAMP_A_COMPARE: 0x490910,
  CLAMP_A_STORE: 0x490944,
  CLAMP_A_AFTER_STORE: 0x49094c,
  CLAMP_B_COMPARE: 0x49096c,
  CLAMP_B_STORE: 0x4909a0,
  CLAMP_B_AFTER_STORE: 0x4909a8,
  COPY_TO_ACTIVE_READ: 0x490a84,
  COPY_TO_ACTIVE_STORE: 0x490a8c
};

const LIMIT_PER_POINT = 30;
const counts = Object.create(null);
let qti = null;

function count(name) {
  counts[name] = (counts[name] || 0) + 1;
  return counts[name] <= LIMIT_PER_POINT ? counts[name] : 0;
}

function safeReg(ctx, name) {
  try {
    const value = ctx[name];
    return value === undefined ? '<unavailable>' : value.toString();
  } catch (e) {
    return '<register-error:' + e + '>';
  }
}

function safeReg32(ctx, name) {
  try {
    const value = ctx[name];
    return value === undefined ? '<unavailable>' : '0x' + value.toUInt32().toString(16) +
      ' (' + value.toUInt32() + ')';
  } catch (e) {
    return '<register-error:' + e + '>';
  }
}

function safeU64(address) {
  try {
    if (address.isNull()) return '<null>';
    return '0x' + address.readU64().toString(16);
  } catch (e) {
    return '<read-error:' + e + '>';
  }
}

function safeU32(address) {
  try {
    if (address.isNull()) return '<null>';
    const value = address.readU32();
    return '0x' + value.toString(16) + ' (' + value + ')';
  } catch (e) {
    return '<read-error:' + e + '>';
  }
}

function objectField(object, offset) {
  try {
    if (object.isNull()) return '<null-object>';
    return safeU64(object.add(offset));
  } catch (e) {
    return '<field-error:' + e + '>';
  }
}

function safeU8(address) {
  try {
    return '0x' + address.readU8().toString(16);
  } catch (e) {
    return '<read-error:' + e + '>';
  }
}

function safeBytes(address, size) {
  try {
    if (address.isNull()) return '<null>';
    return hexdump(address, { length: size, header: false, ansi: false });
  } catch (e) {
    return '<dump-error:' + e + '>';
  }
}

function hook(name, offset, callback) {
  const address = qti.base.add(offset);
  Interceptor.attach(address, callback);
  console.log('[LHDC-QTI-NORMALIZE] HOOKED ' + name + ' @ ' + address +
    ' (+0x' + offset.toString(16) + ')');
}

function snapshot(label, ctx, includeStack) {
  const object = ctx.x20;
  const sp = ctx.sp;
  let line = '[LHDC-QTI-NORMALIZE] ' + label +
    ' tid=' + Process.getCurrentThreadId() +
    ' object=' + safeReg(ctx, 'x20') +
    ' savedUser(+0x1c8)=' + objectField(object, 0x1c8) +
    ' active(+0xc8)=' + objectField(object, 0xc8) +
    ' secondary(+0x208)=' + objectField(object, 0x208) +
    ' x8=' + safeReg(ctx, 'x8') +
    ' x24=' + safeReg32(ctx, 'x24') +
    ' x25=' + safeReg32(ctx, 'x25');
  if (includeStack) {
    line += ' stack[0x168..0x197]=' + safeBytes(sp.add(0x168), 0x30) +
      ' byte173=' + safeU8(sp.add(0x173)) +
      ' byte174=' + safeU8(sp.add(0x174));
  }
  console.log(line);
}

function install(module) {
  if (qti !== null) return;
  qti = module;

  console.log('[LHDC-QTI-NORMALIZE] START pid=' + Process.id +
    ' arch=' + Process.arch + ' base=' + qti.base +
    ' size=0x' + qti.size.toString(16));

  hook('USER_CONFIG_NORMALIZE_ENTRY', OFFSETS.USER_CONFIG_NORMALIZE_ENTRY, {
    onEnter() {
      const n = count('normalize');
      if (n) snapshot('NORMALIZE_ENTRY #' + n, this.context, true);
    }
  });

  hook('DEFAULT_8004_STORE', OFFSETS.DEFAULT_8004_STORE, {
    onEnter() {
      const n = count('default');
      if (n) snapshot('DEFAULT_8004_STORE #' + n, this.context, true);
    }
  });

  hook('CLAMP_A_COMPARE', OFFSETS.CLAMP_A_COMPARE, {
    onEnter() {
      const n = count('cmpA');
      if (n) snapshot('CLAMP_A_COMPARE #' + n, this.context, true);
    }
  });

  hook('CLAMP_A_STORE', OFFSETS.CLAMP_A_STORE, {
    onEnter() {
      const n = count('storeA');
      if (n) snapshot('CLAMP_A_STORE_BEFORE #' + n, this.context, true);
    }
  });

  hook('CLAMP_A_AFTER_STORE', OFFSETS.CLAMP_A_AFTER_STORE, {
    onEnter() {
      const n = count('afterA');
      if (n) snapshot('CLAMP_A_AFTER_STORE #' + n, this.context, false);
    }
  });

  hook('CLAMP_B_COMPARE', OFFSETS.CLAMP_B_COMPARE, {
    onEnter() {
      const n = count('cmpB');
      if (n) snapshot('CLAMP_B_COMPARE #' + n, this.context, true);
    }
  });

  hook('CLAMP_B_STORE', OFFSETS.CLAMP_B_STORE, {
    onEnter() {
      const n = count('storeB');
      if (n) snapshot('CLAMP_B_STORE_BEFORE #' + n, this.context, true);
    }
  });

  hook('CLAMP_B_AFTER_STORE', OFFSETS.CLAMP_B_AFTER_STORE, {
    onEnter() {
      const n = count('afterB');
      if (n) snapshot('CLAMP_B_AFTER_STORE #' + n, this.context, false);
    }
  });

  hook('COPY_TO_ACTIVE_READ', OFFSETS.COPY_TO_ACTIVE_READ, {
    onEnter() {
      const n = count('copyRead');
      if (n) snapshot('COPY_TO_ACTIVE_READ #' + n, this.context, false);
    }
  });

  hook('COPY_TO_ACTIVE_STORE', OFFSETS.COPY_TO_ACTIVE_STORE, {
    onEnter() {
      const n = count('copyWrite');
      if (n) snapshot('COPY_TO_ACTIVE_STORE_BEFORE #' + n, this.context, false);
    }
  });

  console.log('[LHDC-QTI-NORMALIZE] Read-only hooks installed.');
}

const loaded = Process.findModuleByName(MODULE_NAME);
if (loaded !== null) {
  install(loaded);
} else {
  Process.attachModuleObserver({
    onAdded(module) {
      if (module.name === MODULE_NAME) install(module);
    }
  });
}
