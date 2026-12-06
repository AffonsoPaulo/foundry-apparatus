// Spec 004 T024 spike: a machine recipe added through CraftTweaker's generic JSON recipe support, and a removal by name.
<recipetype:foundry_apparatus:machine_recipe>.addJsonRecipe("ct_brick", {
    schema_version: 1,
    machines: ["fatest:mini_press"],
    duration: 20,
    inputs: [{type: "item", id: "minecraft:clay_ball", amount: 1}],
    outputs: [{type: "item", id: "minecraft:brick", amount: 1}]
});
<recipetype:foundry_apparatus:machine_recipe>.removeByName("fatest:transfer_upgrade_item");
