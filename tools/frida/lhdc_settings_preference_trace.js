'use strict';

/*
 * Read-only Frida trace for the Xiaomi LHDC V5 Developer-options preference.
 * Attach to com.android.settings, open Developer options, select one LHDC row,
 * leave the dialog, then open it again. The script does not change arguments,
 * return values, preferences, files, or Bluetooth configuration.
 */

const PREFIX = '[LHDC-SETTINGS-TRACE] ';
const TARGET_SUFFIXES = [
  'BluetoothLHDCAudioQualityPreferenceController',
  'BluetoothA2dpConfigStore',
  'AbstractBluetoothDialogPreferenceController',
  'BluetoothQualityDialogPreferenceController'
];
const INTERESTING = /(lhdc|writeConfiguration|createCodecConfig|current|quality|index|read|restore|preference|config|onPreferenceChange|onClick)/i;
const seenClasses = Object.create(null);
const seenHooks = Object.create(null);

function log(message) {
  console.log(PREFIX + message);
}

function safeString(value) {
  if (value === null || value === undefined) return String(value);
  try {
    if (value.$className) {
      return value.$className + ':' + value.toString();
    }
  } catch (_) {}
  try {
    return String(value);
  } catch (_) {
    return '<unprintable>';
  }
}

function describeBundle(bundle) {
  if (!bundle) return String(bundle);
  try {
    const keys = bundle.keySet().toArray();
    const out = {};
    for (let i = 0; i < keys.length; i++) {
      const key = String(keys[i]);
      out[key] = safeString(bundle.get(key));
    }
    return JSON.stringify(out);
  } catch (e) {
    return safeString(bundle);
  }
}

function methodSignature(method) {
  try {
    const args = method.getParameterTypes();
    const names = [];
    for (let i = 0; i < args.length; i++) names.push(String(args[i].getName()));
    return String(method.getName()) + '(' + names.join(',') + '):' + method.getReturnType().getName();
  } catch (e) {
    return safeString(method);
  }
}

function hookInterestingMethods(className, factory) {
  let wrapper;
  try {
    wrapper = factory.use(className);
  } catch (e) {
    log('cannot use ' + className + ': ' + e);
    return;
  }

  let current;
  try { current = wrapper.class; } catch (_) { return; }
  let depth = 0;
  while (current && depth < 8) {
    let currentName;
    try { currentName = String(current.getName()); } catch (_) { break; }
    if (currentName === 'java.lang.Object') break;

    let methods = [];
    try {
      const declared = current.getDeclaredMethods();
      for (let i = 0; i < declared.length; i++) {
        const signature = methodSignature(declared[i]);
        if (INTERESTING.test(signature)) methods.push({ name: String(declared[i].getName()), signature: signature });
      }
    } catch (e) {
      log('method enumeration failed for ' + currentName + ': ' + e);
    }

    if (methods.length) {
      log('METHODS ' + currentName + ': ' + methods.map(x => x.signature).join(' | '));
    }

    try {
      const fields = current.getDeclaredFields();
      const found = [];
      for (let i = 0; i < fields.length; i++) {
        const name = String(fields[i].getName());
        if (INTERESTING.test(name) || /mBluetoothA2dpConfigStore|mPreference|mDevice|mBluetoothA2dp/i.test(name)) {
          found.push(name + ':' + fields[i].getType().getName());
        }
      }
      if (found.length) log('FIELDS ' + currentName + ': ' + found.join(' | '));
    } catch (_) {}

    // Hook matching methods, preserving original arguments and return values.
    const hookNames = {};
    for (let i = 0; i < methods.length; i++) hookNames[methods[i].name] = true;
    Object.keys(hookNames).forEach(function (methodName) {
      let member;
      try { member = wrapper[methodName]; } catch (_) { return; }
      if (!member || !member.overloads) return;
      member.overloads.forEach(function (overload) {
        const signature = methodName + '(' + overload.argumentTypes.map(t => t.className).join(',') + ')';
        const hookKey = className + '#' + signature;
        if (seenHooks[hookKey]) return;
        seenHooks[hookKey] = true;
        try {
          overload.implementation = function () {
            const args = Array.prototype.slice.call(arguments);
            log('CALL ' + hookKey + ' args=[' + args.map(safeString).join(', ') + ']');
            const result = overload.apply(this, args);
            log('RETURN ' + hookKey + ' result=' + safeString(result));
            return result;
          };
          log('HOOKED ' + hookKey);
        } catch (e) {
          log('HOOK-FAILED ' + hookKey + ': ' + e);
        }
      });
    });

    try { current = current.getSuperclass(); } catch (_) { break; }
    depth++;
  }
}

function inspectClass(className, loader) {
  if (seenClasses[className]) return;
  seenClasses[className] = true;
  try {
    const factory = loader ? Java.ClassFactory.get(loader) : Java;
    hookInterestingMethods(className, factory);
  } catch (e) {
    log('inspect failed for ' + className + ': ' + e);
  }
}

function matchesTarget(name) {
  for (let i = 0; i < TARGET_SUFFIXES.length; i++) {
    if (name.endsWith(TARGET_SUFFIXES[i])) return true;
  }
  return false;
}

Java.perform(function () {
  log('attached to Settings process; read-only trace active');

  // Observe classes as the Settings screen loads them lazily.
  try {
    const ClassLoader = Java.use('java.lang.ClassLoader');
    const loadOne = ClassLoader.loadClass.overload('java.lang.String');
    loadOne.implementation = function (name) {
      const result = loadOne.call(this, name);
      try {
        const className = String(name);
        if (matchesTarget(className)) inspectClass(className, this);
      } catch (_) {}
      return result;
    };
    const loadTwo = ClassLoader.loadClass.overload('java.lang.String', 'boolean');
    loadTwo.implementation = function (name, resolve) {
      const result = loadTwo.call(this, name, resolve);
      try {
        const className = String(name);
        if (matchesTarget(className)) inspectClass(className, this);
      } catch (_) {}
      return result;
    };
    log('ClassLoader observers installed');
  } catch (e) {
    log('ClassLoader observer install failed: ' + e);
  }

  // Inspect classes already loaded before Frida attached.
  try {
    const loaded = Java.enumerateLoadedClassesSync();
    loaded.forEach(function (name) {
      if (matchesTarget(name)) inspectClass(name, null);
    });
  } catch (e) {
    log('loaded-class enumeration failed: ' + e);
  }

  // Observe calls to our exported preference provider from Settings.
  try {
    const ContentResolver = Java.use('android.content.ContentResolver');
    const call = ContentResolver.call.overload(
      'android.net.Uri', 'java.lang.String', 'java.lang.String', 'android.os.Bundle');
    call.implementation = function (uri, method, arg, extras) {
      const uriText = safeString(uri);
      if (uriText.indexOf('org.eneizem.lhdcbitratefix.preferences') >= 0) {
        log('PROVIDER-CALL method=' + method + ' key=' + arg + ' extras=' + describeBundle(extras));
        const result = call.call(this, uri, method, arg, extras);
        log('PROVIDER-RETURN method=' + method + ' result=' + describeBundle(result));
        return result;
      }
      return call.call(this, uri, method, arg, extras);
    };
    log('ContentResolver provider-call observer installed');
  } catch (e) {
    log('provider-call observer unavailable: ' + e);
  }

  log('Ready. Open the LHDC quality dialog, select one row, exit, then reopen it.');
});
