'use strict';

// Read-only trace for the LHDC V5 user-config value while QTI processes
// peer codec information. Exact offsets are for the verified device build.
// No memory, arguments, registers, or return values are modified.

const MODULE_NAME = 'libbluetooth_qti.so';
const OFFSETS = {
  PARSE_CODEC_INFO: 0x48e2fc,
  BEFORE_USER_CONFIG_COPYBACK: 0x48f6f4,
  AFTER_USER_CONFIG_COPYBACK: 0x48f744,
  AFTER_SET_CODEC_CONFIG_CALL: 0x469a84,
  BEFORE_ENCODER_CALLBACK: 0x469c9c
};

let qti = null;
const counts = Object.create(null);
const LIMIT = 20;

function logCount(name) {
  counts[name] = (counts[name] || 0) + 1;
  return counts[name] <= LIMIT ? counts[name] : 0;
}

function safeU32(p, off) {
  try {
    if (p.isNull()) return 'null';
    const v = p.add(off || 0).readU32();
    return '0x' + v.toString(16) + ' (' + v + ')';
  } catch (e) {
    return '<read-error:' + e + '>';
  }
}

function safeHex(p, len) {
  try {
    if (p.isNull()) return '<null>';
    return hexdump(p, { length: len, header: false, ansi: false });
  } catch (e) {
    return '<dump-error:' + e + '>';
  }
}

function rel(p) {
  try {
    return MODULE_NAME + '+0x' + p.sub(qti.base).toString(16);
  } catch (_) {
    return p.toString();
  }
}

function objectState(obj) {
  return 'object=' + obj +
    ' active(+0xc8)=' + safeU32(obj, 0xc8) +
    ' userConfig(+0x1c8)=' + safeU32(obj, 0x1c8) +
    ' secondary(+0x208)=' + safeU32(obj, 0x208);
}

function install(module) {
  if (qti !== null) return;
  qti = module;
  console.log('[LHDC-QTI-MUTATE] START pid=' + Process.id +
    ' arch=' + Process.arch + ' base=' + qti.base);

  Interceptor.attach(qti.base.add(OFFSETS.PARSE_CODEC_INFO), {
    onEnter(args) {
      this.seq = logCount('parse');
      if (!this.seq) return;
      this.out = args[0];
      this.info = args[1];
      console.log('[LHDC-QTI-MUTATE] PARSE_INFO ENTER #' + this.seq +
        ' out=' + this.out + ' info=' + this.info +
        ' flag=' + args[2].toInt32() + ' mode=' + args[3].toInt32() +
        ' infoBytes=' + safeHex(this.info, 16));
    },
    onLeave(retval) {
      if (!this.seq) return;
      console.log('[LHDC-QTI-MUTATE] PARSE_INFO LEAVE #' + this.seq +
        ' status=' + retval.toInt32() +
        ' parsed=' + safeHex(this.out, 24));
    }
  });
  console.log('[LHDC-QTI-MUTATE] HOOKED PARSE_CODEC_INFO +0x48e2fc');

  Interceptor.attach(qti.base.add(OFFSETS.BEFORE_USER_CONFIG_COPYBACK), {
    onEnter() {
      const n = logCount('beforeCopy');
      if (!n) return;
      const sp = this.context.sp;
      const obj = this.context.x20;
      console.log('[LHDC-QTI-MUTATE] BEFORE_COPYBACK #' + n +
        ' stackUserCodecSpecific1(sp+0x78)=' + safeU32(sp, 0x78) +
        ' stackUserBytes(sp+0x60)[0..31]=' + safeHex(sp.add(0x60), 32) +
        ' ' + objectState(obj));
    }
  });
  console.log('[LHDC-QTI-MUTATE] HOOKED BEFORE_USER_CONFIG_COPYBACK +0x48f6f4');

  Interceptor.attach(qti.base.add(OFFSETS.AFTER_USER_CONFIG_COPYBACK), {
    onEnter() {
      const n = logCount('afterCopy');
      if (!n) return;
      const obj = this.context.x20;
      console.log('[LHDC-QTI-MUTATE] AFTER_COPYBACK #' + n +
        ' ' + objectState(obj));
    }
  });
  console.log('[LHDC-QTI-MUTATE] HOOKED AFTER_USER_CONFIG_COPYBACK +0x48f744');

  Interceptor.attach(qti.base.add(OFFSETS.AFTER_SET_CODEC_CONFIG_CALL), {
    onEnter() {
      const n = logCount('afterSetConfig');
      if (!n) return;
      const obj = this.context.x21;
      console.log('[LHDC-QTI-MUTATE] AFTER_SET_CODEC_CONFIG #' + n +
        ' handlerResult=' + this.context.x0.toInt32() +
        ' ' + objectState(obj) +
        ' caller=' + rel(this.returnAddress));
    }
  });
  console.log('[LHDC-QTI-MUTATE] HOOKED AFTER_SET_CODEC_CONFIG_CALL +0x469a84');

  Interceptor.attach(qti.base.add(OFFSETS.BEFORE_ENCODER_CALLBACK), {
    onEnter() {
      const n = logCount('beforeEncoder');
      if (!n) return;
      const obj = this.context.x21;
      console.log('[LHDC-QTI-MUTATE] BEFORE_ENCODER_CALLBACK #' + n +
        ' ' + objectState(obj));
    }
  });
  console.log('[LHDC-QTI-MUTATE] HOOKED BEFORE_ENCODER_CALLBACK +0x469c9c');

  console.log('[LHDC-QTI-MUTATE] Read-only hooks installed.');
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
