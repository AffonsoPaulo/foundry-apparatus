// Spec 004 T022a: the behaviours of the hooks, bound again on every /reload. 'never_bound' is left out on purpose
// (FA-COMPAT-014), 'explodes' throws (FA-COMPAT-015) and 'not_declared_anywhere' was never declared.
FoundryApparatusEvents.bindHooks(event => {
  event.condition('hot_enough', ctx => ctx.variable('heat') > ctx.args.threshold)
  event.action('vent', ctx => {
    ctx.setVariable('heat', ctx.args.to)
  })
  event.condition('explodes', ctx => {
    throw new Error('boom from the test script')
  })
  event.condition('not_declared_anywhere', ctx => true)
})
