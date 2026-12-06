// Spec 004 T022a: KubeJS hooks declared at startup, used by fatest:kubejs_hook_box.
FoundryApparatusEvents.registerHooks(event => {
  event.condition('hot_enough')
  event.action('vent')
  event.condition('explodes')
  event.condition('never_bound')
})
