# Archived experiment — do not install

The old standalone module called `lhdc_flag_test` overlaid `/product/etc/device_features/sweet.xml` with `support_lhdc=true` and later also gained a boot service that forced:

```sh
resetprop -n -p persist.bluetooth.a2dp_offload.disabled true
```

The feature-flag overlay was a useful first test and has been moved into the main module as fix #1.

The property-forcing service was a failed experiment. It made `A2dpOffloadEnabled: false`, but phone music stopped routing to OPPO Enco X3s. Returning the property to `false` and disabling the service restored sound. The property override is deliberately not present in the current module.

Do not copy this service into a new module or enable the property as an LHDC prerequisite. See [the research log](../../docs/RESEARCH.md) for the diagnostic chronology.
