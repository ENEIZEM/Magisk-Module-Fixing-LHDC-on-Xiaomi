'use strict';

// TEMPORARY IN-MEMORY TEST ONLY.
// Correct the LHDC V5 P7 min/max normalization in the live, verified QTI
// library. No file or Android partition is modified. Restart Bluetooth/reboot
// to restore the stock code.

const QTI_NAME = 'libbluetooth_qti.so';
const ENC_NAME = 'liblhdcv5BT_enc.so';
const QTI_SIZE = 0x7d4000;
const RANGE_START = 0x4908f8;
const RANGE_END = 0x49097c;
const RANGE_SIZE = RANGE_END - RANGE_START;

const PATCHES = [
  { off: 0x4908f8, old: 'e9 a0 80 52', neu: '89 21 81 52', name: 'max table low half' },
  { off: 0x4908fc, old: 'c9 e0 a0 72', neu: '49 61 a1 72', name: 'max table high half' },
  { off: 0x49090c, old: '19 09 00 12', neu: '19 0d 00 12', name: 'max lookup mask' },
  { off: 0x490918, old: '08 09 40 92', neu: '08 0d 40 92', name: 'max clamp mask' },
  { off: 0x490954, old: '09 20 80 52', neu: '89 a0 80 52', name: 'min table low half' },
  { off: 0x490958, old: '69 a0 a0 72', neu: 'e9 20 a1 72', name: 'min table high half' },
  { off: 0x490968, old: '19 09 00 12', neu: '19 0d 00 12', name: 'min lookup mask' },
  { off: 0x490974, old: '08 09 40 92', neu: '08 0d 40 92', name: 'min clamp mask' }
];

function bytesFromHex(s) {
  // One backslash is intentional: split on ordinary whitespace.
  return s.trim().split(/\s+/).map(x => parseInt(x, 16));
}

function readBytes(address, size) {
  const data = address.readByteArray(size);
  if (data === null) throw new Error('readByteArray returned null at ' + address);
  return Array.from(new Uint8Array(data));
}

function toHex(bytes) {
  return bytes.map(x => x.toString(16).padStart(2, '0')).join(' ');
}

function equalBytes(a, b) {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}

function installEncoderHooks() {
  const enc = Process.findModuleByName(ENC_NAME);
  if (enc === null) {
    console.log('[LHDC-ZERO-LIMIT-TEST] ENCODER_NOT_LOADED; start LHDC playback before running the test.');
    return;
  }

  function hookSetter(name, label) {
    const address = enc.findExportByName(name);
    if (address === null) {
      console.log('[LHDC-ZERO-LIMIT-TEST] EXPORT_MISSING ' + name);
      return;
    }
    Interceptor.attach(address, {
      onEnter(args) {
        this.handle = args[0];
        this.index = args[1].toInt32();
        console.log('[LHDC-ZERO-LIMIT-TEST] ' + label +
          ' ENTER index=' + this.index + ' handle=' + this.handle);
      },
      onLeave(retval) {
        console.log('[LHDC-ZERO-LIMIT-TEST] ' + label +
          ' LEAVE status=' + retval.toInt32());
      }
    });
    console.log('[LHDC-ZERO-LIMIT-TEST] HOOKED ' + name);
  }

  hookSetter('lhdcv5BT_set_max_bitrate', 'SET_MAX');
  hookSetter('lhdcv5BT_set_min_bitrate', 'SET_MIN');
  hookSetter('lhdcv5BT_set_bitrate', 'SET_TARGET');
}

function main() {
  if (Process.arch !== 'arm64') {
    throw new Error('Expected arm64 process; refusing to patch. arch=' + Process.arch);
  }

  const qti = Process.findModuleByName(QTI_NAME);
  if (qti === null) throw new Error(QTI_NAME + ' is not loaded');
  if (qti.size !== QTI_SIZE) {
    throw new Error('Unexpected QTI module size 0x' + qti.size.toString(16) +
      '; expected 0x' + QTI_SIZE.toString(16));
  }

  console.log('[LHDC-ZERO-LIMIT-TEST] START pid=' + Process.id +
    ' QTI base=' + qti.base + ' size=0x' + qti.size.toString(16));
  console.log('[LHDC-ZERO-LIMIT-TEST] PRECHECK_BEGIN patches=' + PATCHES.length);

  // Validate all eight instructions before writing anything.
  let alreadyPatched = 0;
  for (const p of PATCHES) {
    const actual = readBytes(qti.base.add(p.off), 4);
    const oldBytes = bytesFromHex(p.old);
    const newBytes = bytesFromHex(p.neu);

    if (equalBytes(actual, newBytes)) {
      alreadyPatched++;
      console.log('[LHDC-ZERO-LIMIT-TEST] PRECHECK_ALREADY_PATCHED +0x' +
        p.off.toString(16) + ' ' + p.name);
    } else if (equalBytes(actual, oldBytes)) {
      console.log('[LHDC-ZERO-LIMIT-TEST] PRECHECK_OK +0x' +
        p.off.toString(16) + ' ' + p.name + ' bytes=' + toHex(actual));
    } else {
      throw new Error('Guard mismatch at +0x' + p.off.toString(16) +
        ' (' + p.name + '): expected old [' + p.old + '] or new [' + p.neu +
        '], got [' + toHex(actual) + ']. No code was changed.');
    }
  }

  if (alreadyPatched !== 0 && alreadyPatched !== PATCHES.length) {
    throw new Error('Mixed old/new instruction state (' + alreadyPatched +
      '/' + PATCHES.length + '). Refusing to continue.');
  }

  if (alreadyPatched === PATCHES.length) {
    console.log('[LHDC-ZERO-LIMIT-TEST] PATCH_ALREADY_PRESENT');
  } else {
    console.log('[LHDC-ZERO-LIMIT-TEST] PRECHECK_PASSED; preparing in-memory patch.');
    const patchAddress = qti.base.add(RANGE_START);
    const block = readBytes(patchAddress, RANGE_SIZE);

    for (const p of PATCHES) {
      const replacement = bytesFromHex(p.neu);
      const at = p.off - RANGE_START;
      for (let i = 0; i < replacement.length; i++) block[at + i] = replacement[i];
    }

    console.log('[LHDC-ZERO-LIMIT-TEST] PATCH_WRITE_BEGIN size=0x' +
      RANGE_SIZE.toString(16));
    Memory.patchCode(patchAddress, RANGE_SIZE, code => {
      code.writeByteArray(Uint8Array.from(block));
    });
    console.log('[LHDC-ZERO-LIMIT-TEST] PATCH_WRITE_RETURNED');
  }

  // Verify each instruction in the live process.
  for (const p of PATCHES) {
    const actual = readBytes(qti.base.add(p.off), 4);
    const expected = bytesFromHex(p.neu);
    if (!equalBytes(actual, expected)) {
      throw new Error('Post-patch verification failed at +0x' +
        p.off.toString(16) + ': expected [' + p.neu +
        '], got [' + toHex(actual) + ']');
    }
    console.log('[LHDC-ZERO-LIMIT-TEST] PATCHED +0x' +
      p.off.toString(16) + ' ' + p.name + ' = ' + toHex(actual));
  }

  console.log('[LHDC-ZERO-LIMIT-TEST] ALL_PATCHES_VERIFIED');
  console.log('[LHDC-ZERO-LIMIT-TEST] Semantics: P7 max=0 -> no upper cap (1000); min=0 -> no lower floor (64).');
  console.log('[LHDC-ZERO-LIMIT-TEST] Now switch Auto -> 900 once while LHDC audio is playing.');
  console.log('[LHDC-ZERO-LIMIT-TEST] Runtime-only: restart com.android.bluetooth or reboot to restore original code.');

  installEncoderHooks();
}

try {
  main();
} catch (e) {
  console.log('[LHDC-ZERO-LIMIT-TEST] ERROR ' + e +
    (e.stack ? '\n' + e.stack : ''));
}
