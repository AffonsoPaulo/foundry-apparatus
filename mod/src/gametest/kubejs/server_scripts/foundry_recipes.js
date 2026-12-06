// Spec 004 T024 spike: a machine recipe written in KubeJS with no plugin, and a removal by id.
ServerEvents.recipes(event => {
  event.custom({
    schema_version: 1,
    type: 'foundry_apparatus:machine_recipe',
    machines: ['fatest:mini_press'],
    duration: 20,
    inputs: [{ type: 'foundry_apparatus:item', id: 'minecraft:clay_ball', amount: 1 }],
    outputs: [{ type: 'foundry_apparatus:item', id: 'minecraft:brick', amount: 1 }]
  }).id('fatest:kubejs_brick')
})

// A recipe from the pack folder, removed by id: shows whether KubeJS sees pack-folder recipes.
ServerEvents.recipes(event => {
  event.remove({ id: 'fatest:transfer_upgrade_item' })
})

// The shortcut form and an invalid recipe (unknown machine).
ServerEvents.recipes(event => {
  event.recipes.foundry_apparatus.machine_recipe({
    schema_version: 1,
    machines: ['fatest:mini_press'],
    duration: 40,
    inputs: [{ type: 'item', id: 'minecraft:snowball', amount: 1 }],
    outputs: [{ type: 'item', id: 'minecraft:ice', amount: 1 }]
  }).id('fatest:kubejs_shortcut')
  event.custom({
    schema_version: 1,
    type: 'foundry_apparatus:machine_recipe',
    machines: ['fatest:no_such_machine'],
    duration: 20,
    inputs: [{ type: 'foundry_apparatus:item', id: 'minecraft:dirt', amount: 1 }],
    outputs: [{ type: 'foundry_apparatus:item', id: 'minecraft:stone', amount: 1 }]
  }).id('fatest:kubejs_broken')
  // A typo in a typed recipe: reported at this line, with a suggestion (spec 004 T021).
  event.recipes.foundry_apparatus.machine_recipe('fatest:mini_pres', 'minecraft:gold_nugget').id('fatest:kubejs_typo')
})

// Overriding a pack-folder recipe: a script recipe with the same id.
ServerEvents.recipes(event => {
  event.recipes.foundry_apparatus.machine_recipe({
    schema_version: 1,
    machines: ['fatest:mini_press'],
    duration: 77,
    inputs: [{ type: 'item', id: 'minecraft:cobblestone', amount: 1 }],
    outputs: [{ type: 'item', id: 'minecraft:gravel', amount: 1 }]
  }).id('fatest:transfer_other')
})

// Spec 004 T022: the typed schema. Its constructors, the 'machine' alias and builder methods.
ServerEvents.recipes(event => {
  event.recipes.foundry_apparatus.machine_recipe('fatest:mini_press', ['minecraft:diamond'], ['2x minecraft:coal'], 30)
    .priority(5)
    .id('fatest:kubejs_typed')
  event.recipes.foundry_apparatus.machine(['fatest:mini_press'], 'minecraft:emerald', '#minecraft:logs')
    .id('fatest:kubejs_alias')
  event.recipes.foundry_apparatus.machine_recipe('fatest:mini_press', 'minecraft:gold_block')
    .input('9x minecraft:gold_ingot')
    .duration('2s')
    .allowOverclock(false)
    .id('fatest:kubejs_builder')
})

// Removal and replacement by output, machine and input, which plain KubeJS can't do for machine recipes.
ServerEvents.recipes(event => {
  event.remove({ type: 'foundry_apparatus:machine_recipe', output: 'minecraft:iron_nugget' })
  event.remove({ machine: 'fatest:hud_press' })
  event.remove({ machine: 'fatest:transfer_press', input: 'minecraft:diamond' })
  event.replaceInput({ machine: 'fatest:import_furnace' }, 'minecraft:raw_gold', '#c:raw_materials/copper')
  event.replaceOutput({ machine: 'fatest:import_furnace' }, 'minecraft:gold_ingot', 'minecraft:copper_ingot')
  // matches nothing: FA-COMPAT-013. The lookup after it matches nothing too, but a lookup is never reported.
  event.remove({ machine: 'fatest:mini_press', output: 'minecraft:dragon_egg' })
  event.findRecipes({ machine: 'fatest:no_such_machine' })
})

// The portal's other forms: stacks, fluids and objects in one list, and the chained methods.
ServerEvents.recipes(event => {
  event.recipes.foundry_apparatus.machine_recipe(
    'fatest:all_resources',
    [Item.of('minecraft:gold_ingot', 2), { type: 'foundry_apparatus:xp', amount: 3 }],
    ['minecraft:iron_ingot', Fluid.of('minecraft:water', 250), { type: 'foundry_apparatus:energy', amount: 2000 }],
    '1s'
  ).id('fatest:kubejs_mixed')
  event.recipes.foundry_apparatus.machine_recipe('example:thermal_press', 'minecraft:iron_block')
    .inputs(['minecraft:iron_ingot', { type: 'foundry_apparatus:energy', amount: 40, consumption: 'per_tick' }])
    .output('minecraft:chain')
    .condition({ type: 'variable_compare', params: { variable: 'heat', op: 'ge', value: 500 } })
    .id('fatest:kubejs_chained')
  event.recipes.foundry_apparatus.machine_recipe('fatest:tiny_press', 'minecraft:lantern', 'minecraft:torch')
    .machine('fatest:hand_press')
    .id('fatest:kubejs_two_machines')
})
