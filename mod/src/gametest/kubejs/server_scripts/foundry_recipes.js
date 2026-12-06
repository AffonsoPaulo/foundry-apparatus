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
