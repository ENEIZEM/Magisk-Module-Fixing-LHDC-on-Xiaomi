'use strict';

// Read-only Frida trace for Qualcomm A2DP/LHDC V5 user-configuration flow.
// Targets the exact libbluetooth_qti.so build inspected for this device.
// No arguments, registers, return values, or target memory are modified.

const MODULE_NAME = 'libbluetooth_qti.so';
const OFFSETS = {
  A2DP_CODECS_SET_USER_CONFIG: 0x46db3c,
  CODEC_CONFIG_SET_USER_CONFIG: 0x4696b8,
  LHDCV5_SET_CODEC_CONFIG: 0x48f548,
  CODEC_CONFIG_UPDATE: 0x469660,
  LHDCV5_UPDATE_ENCODER_USER_CONFIG: 0x49277c
};

const MAX_LOGS = 20;
const counters = Object.create(null);
let qtiModule = null;

function nextCount(name) {
  counters[name] = (counters[name] || 0) + 1;
  return counters[name];
}

function shouldLog(name) {
  return nextCount(name) <= MAX_LOGS;
}

function ptrString(p) {
  try { return p.toString(); } catch (_) { return String(p); }
}

function isReadablePointer(p) {
  try { return p !== null && p !== undefined && !p.isNull(); }
  catch (_) { return false; }
}

function readU32(p, offset) {
  try {
    if (!isReadablePointer(p)) return 'null';
    const value = p.add(offset || 0).readU32();
    return '0x' + value.toString(16) + ' (' + value + ')';
  } catch (e) {
    return '<read-failed:' + e + '>';
  }
}

function readU8(p, offset) {
  try {
    if (!isReadablePointer(p)) return 'null';
    return '0x' + p.add(offset || 0).readU8().toString(16);
  } catch (e) {
    return '<read-failed:' + e + '>';
  }
}

function dumpBytes(p, length) {
  try {
    if (!isReadablePointer(p)) return '<null>';
    return hexdump(p, { length: length, header: false, ansi: false });
  } catch (e) {
    return '<dump-failed:' + e + '>';
  }
}

function relAddress(p) {
  try {
    if (!qtiModule || !isReadablePointer(p)) return ptrString(p);
    return MODULE_NAME + '+0x' + p.sub(qtiModule.base).toString(16);
  } catch (_) {
    return ptrString(p);
  }
}

function fieldSnapshot(object) {
  if (!isReadablePointer(object)) return 'object=<null>';
  return 'activeCodecSpecific1(object+0xc8)=' + readU32(object, 0xc8) +
    ' savedUserCodecSpecific1(object+0x1c8)=' + readU32(object, 0x1c8) +
    ' savedSecondaryCodecSpecific1(object+0x208)=' + readU32(object, 0x208) +
    ' baseConfig(object+0xb0)[0..63]=' + dumpBytes(object.add(0xb0), 64) +
    ' savedUserConfig(object+0x1b0)[0..63]=' + dumpBytes(object.add(0x1b0), 64) +
    ' savedSecondaryConfig(object+0x1f0)[0..63]=' + dumpBytes(object.add(0x1f0), 64);
}

function attachAt(name, offset, callbacks) {
  const address = qtiModule.base.add(offset);
  Interceptor.attach(address, callbacks);
  console.log('[LHDC-QTI-USERCFG] HOOKED ' + name + ' @ ' +
    ptrString(address) + ' (+' + '0x' + offset.toString(16) + ')');
}

function install(module) {
  if (qtiModule !== null) return;
  qtiModule = module;

  console.log('[LHDC-QTI-USERCFG] START pid=' + Process.id +
    ' arch=' + Process.arch);
  console.log('[LHDC-QTI-USERCFG] MODULE ' + MODULE_NAME +
    ' base=' + ptrString(module.base) + ' size=0x' + module.size.toString(16));

  // A2dpCodecs::setCodecUserConfig(this, incoming user codec config, ...)
  // x1 is the user-config structure; its codecSpecific1 field is at +0x18.
  attachAt('A2DP_CODECS_SET_USER_CONFIG', OFFSETS.A2DP_CODECS_SET_USER_CONFIG, {
    onEnter(args) {
      this.seq = shouldLog('wrapper') ? counters.wrapper : 0;
      if (!this.seq) return;
      this.userConfig = args[1];
      this.thisPtr = args[0];
      console.log('[LHDC-QTI-USERCFG] WRAPPER ENTER #' + this.seq +
        ' this=' + ptrString(args[0]) +
        ' userConfig=' + ptrString(args[1]) +
        ' codecSpecific1(+0x18)=' + readU32(args[1], 0x18) +
        ' bytes[0..63]=' + dumpBytes(args[1], 64) +
        ' caller=' + relAddress(this.returnAddress));
    },
    onLeave(retval) {
      if (!this.seq) return;
      console.log('[LHDC-QTI-USERCFG] WRAPPER LEAVE #' + this.seq +
        ' retval=' + retval.toInt32());
    }
  });

  // A2dpCodecConfig::setCodecUserConfig(...), virtual slot 5 of the observed
  // LHDC V5 source object's vtable. x1 is incoming user config, x2 is the
  // secondary config snapshot, x4 is the vendor codec-info byte pointer.
  attachAt('CODEC_CONFIG_SET_USER_CONFIG', OFFSETS.CODEC_CONFIG_SET_USER_CONFIG, {
    onEnter(args) {
      this.seq = shouldLog('codecSetter') ? counters.codecSetter : 0;
      if (!this.seq) return;
      this.object = args[0];
      this.userConfig = args[1];
      this.secondaryConfig = args[2];
      this.vendorInfo = args[4];
      this.updateFlag = args[5].toInt32();
      console.log('[LHDC-QTI-USERCFG] CODEC_SET ENTER #' + this.seq +
        ' object=' + ptrString(this.object) +
        ' inputCodecSpecific1(+0x18)=' + readU32(this.userConfig, 0x18) +
        ' secondaryCodecSpecific1(+0x18)=' + readU32(this.secondaryConfig, 0x18) +
        ' updateFlag=' + this.updateFlag +
        ' vendorInfo=' + ptrString(this.vendorInfo) +
        ' vendorBytes[0..15]=' + dumpBytes(this.vendorInfo, 16) +
        ' caller=' + relAddress(this.returnAddress));
      console.log('[LHDC-QTI-USERCFG] CODEC_SET INPUT bytes[0..63]=' +
        dumpBytes(this.userConfig, 64));
      console.log('[LHDC-QTI-USERCFG] CODEC_SET BEFORE ' +
        fieldSnapshot(this.object));
    },
    onLeave(retval) {
      if (!this.seq) return;
      console.log('[LHDC-QTI-USERCFG] CODEC_SET LEAVE #' + this.seq +
        ' retval=' + retval.toInt32());
      console.log('[LHDC-QTI-USERCFG] CODEC_SET AFTER ' +
        fieldSnapshot(this.object));
    }
  });

  // A2dpCodecConfigLhdcV5Base::setCodecConfig(this, vendor codec-info, bool, ...)
  attachAt('LHDCV5_SET_CODEC_CONFIG', OFFSETS.LHDCV5_SET_CODEC_CONFIG, {
    onEnter(args) {
      this.seq = shouldLog('lhdcSetCodec') ? counters.lhdcSetCodec : 0;
      if (!this.seq) return;
      this.object = args[0];
      this.vendorInfo = args[1];
      this.flag = args[2].toInt32();
      console.log('[LHDC-QTI-USERCFG] LHDC_SET_CONFIG ENTER #' + this.seq +
        ' object=' + ptrString(this.object) +
        ' vendorInfo=' + ptrString(this.vendorInfo) +
        ' flag=' + this.flag +
        ' vendorBytes[0..15]=' + dumpBytes(this.vendorInfo, 16) +
        ' ' + fieldSnapshot(this.object) +
        ' caller=' + relAddress(this.returnAddress));
    },
    onLeave(retval) {
      if (!this.seq) return;
      console.log('[LHDC-QTI-USERCFG] LHDC_SET_CONFIG LEAVE #' + this.seq +
        ' retval=' + retval.toInt32() +
        ' ' + fieldSnapshot(this.object));
    }
  });

  // A2dpCodecConfig::updateCodecConfig(this, config, bool) copies 64 bytes
  // into object+0xb0 when the low bit of x2 is set.
  attachAt('CODEC_CONFIG_UPDATE', OFFSETS.CODEC_CONFIG_UPDATE, {
    onEnter(args) {
      this.seq = shouldLog('codecUpdate') ? counters.codecUpdate : 0;
      if (!this.seq) return;
      this.object = args[0];
      this.input = args[1];
      this.flag = args[2].toInt32();
      console.log('[LHDC-QTI-USERCFG] UPDATE_CONFIG ENTER #' + this.seq +
        ' object=' + ptrString(this.object) +
        ' flag=' + this.flag +
        ' incomingCodecSpecific1(+0x18)=' + readU32(this.input, 0x18) +
        ' incoming[0..63]=' + dumpBytes(this.input, 64) +
        ' ' + fieldSnapshot(this.object) +
        ' caller=' + relAddress(this.returnAddress));
    },
    onLeave(retval) {
      if (!this.seq) return;
      console.log('[LHDC-QTI-USERCFG] UPDATE_CONFIG LEAVE #' + this.seq +
        ' retval=' + retval.toInt32() +
        ' ' + fieldSnapshot(this.object));
    }
  });

  // A2dpCodecConfigLhdcV5Source::updateEncoderUserConfig(this, peer params,...)
  attachAt('LHDCV5_UPDATE_ENCODER_USER_CONFIG',
    OFFSETS.LHDCV5_UPDATE_ENCODER_USER_CONFIG, {
      onEnter(args) {
        this.seq = shouldLog('encoderCallback') ? counters.encoderCallback : 0;
        if (!this.seq) return;
        this.object = args[0];
        console.log('[LHDC-QTI-USERCFG] ENCODER_CALLBACK ENTER #' + this.seq +
          ' object=' + ptrString(this.object) +
          ' peerParams=' + ptrString(args[1]) +
          ' peerHeader[0..7]=' + dumpBytes(args[1], 8) +
          ' ' + fieldSnapshot(this.object) +
          ' caller=' + relAddress(this.returnAddress));
      },
      onLeave(retval) {
        if (!this.seq) return;
        console.log('[LHDC-QTI-USERCFG] ENCODER_CALLBACK LEAVE #' + this.seq +
          ' retval=' + retval.toInt32() +
          ' ' + fieldSnapshot(this.object));
      }
    });

  console.log('[LHDC-QTI-USERCFG] Read-only hooks installed; no target data is changed.');
}

const existing = Process.findModuleByName(MODULE_NAME);
if (existing !== null) {
  install(existing);
} else {
  Process.attachModuleObserver({
    onAdded(module) {
      if (module.name === MODULE_NAME) install(module);
    }
  });
}
