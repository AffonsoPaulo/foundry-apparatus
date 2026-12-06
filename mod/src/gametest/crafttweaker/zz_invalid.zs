// Runs last: an invalid machine recipe (unknown machine). CraftTweaker stops at the error, so nothing may follow it.
<recipetype:foundry_apparatus:machine_recipe>.addJsonRecipe("ct_broken", {
    schema_version: 1,
    machines: ["fatest:no_such_machine"],
    duration: 20,
    inputs: [{type: "item", id: "minecraft:dirt", amount: 1}],
    outputs: [{type: "item", id: "minecraft:stone", amount: 1}]
});
