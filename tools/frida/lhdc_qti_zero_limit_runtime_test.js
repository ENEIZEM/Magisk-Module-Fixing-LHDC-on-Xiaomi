'use strict';

// EPHEMERAL TEST ONLY: correct the LHDC V5 min/max table normalization
// inside the live libbluetooth_qti.so of the verified sweet firmware build.
// This does not modify any file or Android partition. Restart Bluetooth or
// reboot to discard the in-memory change.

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
  return s.trim().split(/\\s+/).map(x => parseInt(x, 16));
}
function readBytes(address, size) {
  return Array.from(new Uint8Array(address.readByteArray(size)));
}
function toHex(bytes) {
  return bytes.map(x => x.toString(16).padStart(2, '0')).join(' ');
}
function equalBytes(a, b) {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}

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

// Validate every instruction before writing anything.
for (const p of PATCHES) {
  const actual = readBytes(qti.base.add(p.off), 4);
  const expected = bytesFromHex(p.old);
  if (!equalBytes(actual, expected)) {
    throw new Error('Guard mismatch at +0x' + p.off.toString(16) +
      ' (' + p.name + '): expected [' + p.old + '], got [' + toHex(actual) +
      ']. No code was changed.');
  }
}

// Prepare one contiguous code block and apply all eight instruction edits
// in a single patchCode operation after all guards have passed.
const patchAddress = qti.base.add(RANGE_START);
const block = readBytes(patchAddress, RANGE_SIZE);
for (const p of PATCHES) {
  const replacement = bytesFromHex(p.neu);
  const at = p.off - RANGE_START;
  for (let i = 0; i < replacement.length; i++) block[at + i] = replacement[i];
}
Memory.patchCode(patchAddress, RANGE_SIZE, code => {
  code.writeByteArray(new Uint8Array(block));
});

// Verify every patched instruction in the live process.
for (const p of PATCHES) {
  const actual = readBytes(qti.base.add(p.off), 4);
  const expected = bytesFromHex(p.neu);
  if (!equalBytes(actual, expected)) {
    throw new Error('Post-patch verification failed at +0x' + p.off.toString(16) +
      ': expected [' + p.neu + '], got [' + toHex(actual) + ']');
  }
  console.log('[LHDC-ZERO-LIMIT-TEST] PATCHED +' +
    '0x' + p.off.toString(16) + ' ' + p.name + ' = ' + toHex(actual));
}
console.log('[LHDC-ZERO-LIMIT-TEST] ALL_PATCHES_VERIFIED');
console.log('[LHDC-ZERO-LIMIT-TEST] P7 max=0 now means no upper cap (1000); min=0 means no lower floor (64).');
console.log('[LHDC-ZERO-LIMIT-TEST] Change the codec row once (Auto -> 900) while audio is playing.');
console.log('[LHDC-ZERO-LIMIT-TEST] Runtime-only: restart com.android.bluetooth or reboot to restore original code.');

// Observe the resulting native encoder settings.
const enc = Process.findModuleByName(ENC_NAME);
if (enc === null) {
  console.log('[LHDC-ZERO-LIMIT-TEST] Encoder module not loaded; patch still applied, but no setter hooks installed.');
} else {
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
        console.log('[LHDC-ZERO-LIMIT-TEST] ' + label + ' ENTER index=' +
          this.index + ' handle=' + this.handle);
      },
      onLeave(retval) {
        console.log('[LHDC-ZERO-LIMIT-TEST] ' + label + ' LEAVE status=' + retval.toInt32());
      }
    });
    console.log('[LHDC-ZERO-LIMIT-TEST] HOOKED ' + name);
  }
  hookSetter('lhdcv5BT_set_max_bitrate', 'SET_MAX');
  hookSetter('lhdcv5BT_set_min_bitrate', 'SET_MIN');
  hookSetter('lhdcv5BT_set_bitrate', 'SET_TARGET');
}
