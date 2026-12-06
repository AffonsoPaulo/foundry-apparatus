// Spec 004 T024 spike: a machine recipe added through CraftTweaker's generic JSON recipe support, and a removal by name.
<recipetype:foundry_apparatus:machine_recipe>.addJsonRecipe("ct_brick", {
    schema_version: 1,
    machines: ["fatest:mini_press"],
    duration: 20,
    inputs: [{type: "item", id: "minecraft:clay_ball", amount: 1}],
    outputs: [{type: "item", id: "minecraft:brick", amount: 1}]
});
<recipetype:foundry_apparatus:machine_recipe>.removeByName("fatest:transfer_upgrade_item");

// Spec 004 T023: the typed manager. addRecipe, the builder, and removals by machine, output and input.
<recipetype:foundry_apparatus:machine_recipe>.addRecipe("ct_typed", ["fatest:mini_press"], [<item:minecraft:diamond>],
        [<item:minecraft:coal> * 3], 25);
<recipetype:foundry_apparatus:machine_recipe>.builder("ct_builder")
    .machine("fatest:mini_press")
    .input(<item:minecraft:gold_ingot> * 4)
    .output(<item:minecraft:gold_block>)
    .outputChance(<item:minecraft:gold_nugget> * 2, 25)
    .priority(7)
    .build();
<recipetype:foundry_apparatus:machine_recipe>.removeByMachine("fatest:hud_press");
<recipetype:foundry_apparatus:machine_recipe>.removeByOutput(<item:minecraft:iron_nugget>);
<recipetype:foundry_apparatus:machine_recipe>.removeByInput(<item:minecraft:diamond>);
// matches nothing: FA-COMPAT-013
<recipetype:foundry_apparatus:machine_recipe>.removeByMachine("fatest:no_such_machine");

// The portal's other builder forms: a tag input, fluid, energy, JSON entries, a condition and setField().
<recipetype:foundry_apparatus:machine_recipe>.builder("ct_everything")
    .machine("fatest:all_resources")
    .input(<tag:item:c:ingots/iron> * 2)
    .inputFluid(<fluid:minecraft:water> * 250)
    .energy(2000)
    .output(<item:minecraft:gold_ingot>)
    .outputJson({type: "foundry_apparatus:xp", amount: 3})
    .setField("allow_overclock", false)
    .build();
<recipetype:foundry_apparatus:machine_recipe>.builder("ct_conditioned")
    .machine("example:thermal_press")
    .input(<item:minecraft:iron_ingot>)
    .inputJson({type: "foundry_apparatus:energy", amount: 40, consumption: "per_tick"})
    .output(<item:minecraft:iron_block>)
    .condition({type: "variable_compare", params: {variable: "heat", op: "ge", value: 500}})
    .build();
