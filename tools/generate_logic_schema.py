"""Regenerates the parts of the schemas that mirror the built-in logic vocabulary (BuiltinVocabulary.java):

- logic.schema.json: one $defs entry per trigger, condition and action, the *_entry unions and their wiring into rules
  and node graph nodes;
- machine.schema.json: the "logic-carriers" rules that reject a trigger or action on a machine shape it does not support.

Run it after changing BuiltinVocabulary:  python tools/generate_logic_schema.py
LogicVocabularySchemaTest fails whenever the schemas and the descriptors disagree.
"""
import re,json,collections,sys,os
O=collections.OrderedDict
root=sys.argv[1] if len(sys.argv)>1 else os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src=open(root+'/mod/core/src/main/java/dev/affonso/foundryapparatus/core/api/BuiltinVocabulary.java',encoding='utf-8').read()
body=src[src.index('// Triggers'):src.index('/** A registry')]
CALL=r'(trigger|condition|game|cosmetic)'
entries=[('action' if m.group(1) in ('game','cosmetic') else m.group(1),m.group(2),m.group(3))
         for m in re.finditer(r'\b'+CALL+r'\("([a-z_]+)"(.*?)\)(?=,\s*\n\s*(?://.*\n\s*)?'+CALL+r'\(|\);\s*\n\s*\})',body,re.S)]
C='common.schema.json#/$defs/'
def ref(n): return {"$ref":C+n}
def num(x): return float(x) if '.' in x else int(x)
TYPES={'NUMBER':{"type":"number"},'INTEGER':{"type":"integer"},'BOOLEAN':{"type":"boolean"},'STRING':{"type":"string"},
       'IDENTIFIER':ref('identifier'),'RESOURCE_AMOUNT':ref('resource_amount'),'OBJECT':{"type":"object"},'LIST':{"type":"array"},
       'SCALAR':ref('scalar_or_var'),'REL_POS':ref('rel_pos'),'AREA':ref('area'),'NUMBER_OR_VAR':ref('number_or_var')}
HELPERS={'state("from")':('from',ref('machine_state'),False),'state("to")':('to',ref('machine_state'),False),
         'event()':('event',{"type":"string","pattern":"^[a-z0-9_]{1,32}$"},True),
         'variable(true)':('variable',ref('local_name'),True),
         'comparison(true)':('op',ref('comparison'),True),'comparison(false)':('op',ref('comparison'),False),
         'anchor()':('anchor',ref('anchor'),False)}
NESTED={('condition','all','conditions'):{"type":"array","minItems":1,"maxItems":16,"items":{"$ref":"#/$defs/condition_entry"}},
        ('condition','any','conditions'):{"type":"array","minItems":1,"maxItems":16,"items":{"$ref":"#/$defs/condition_entry"}},
        ('condition','not','condition'):{"$ref":"#/$defs/condition_entry"}}
def params(kind,name,rest):
    items=[]
    for pm in re.finditer(r'(required|optional)\("([a-z_]+)", ValueType\.([A-Z_]+)\)((?:\.\w+\([^)]*\))*)',rest):
        k,pname,t,chain=pm.groups(); sch=dict(TYPES[t])
        r=re.search(r'withRange\(([-\d.]+), ([-\d.]+)\)',chain)
        if r: sch['minimum']=num(r.group(1)); sch['maximum']=num(r.group(2))
        r=re.search(r'withMin\(([-\d.]+)\)',chain)
        if r: sch['minimum']=num(r.group(1))
        r=re.search(r'withAllowedValues\(([^)]*)\)',chain)
        if r:
            a=r.group(1)
            sch=ref('machine_state') if 'STATES' in a else {"enum":["clear","rain","thunder"] if 'WEATHER' in a else re.findall(r'"([^"]+)"',a)}
        items.append((pm.start(),pname,sch,k=='required'))
    for h,(pname,sch,isreq) in HELPERS.items():
        i=rest.find(h)
        if i>=0: items.append((i,pname,sch,isreq))
    items.sort()
    props=O((n,s) for _,n,s,_ in items)
    for (k,n,pn),sch in NESTED.items():
        if k==kind and n==name: props[pn]=sch
    return props,[n for _,n,_,r in items if r]
p=root+'/schemas/v1/logic.schema.json'
d=json.load(open(p,encoding='utf-8'),object_pairs_hook=O); defs=d['$defs']
# Field descriptions written by hand survive regeneration: remembered by JSON path here, put back before writing.
def descriptions(node,path,out):
    if isinstance(node,dict):
        if isinstance(node.get('description'),str): out[path]=node['description']
        for k,v in node.items(): descriptions(v,path+(k,),out)
    elif isinstance(node,list):
        for i,v in enumerate(node): descriptions(v,path+(i,),out)
    return out
kept=descriptions(defs,(),{})
for k in [k for k in defs if k.split('.')[0] in ('trigger','condition','action') or k.endswith('_entry')]: del defs[k]
for kind,name,rest in entries:
    props,req=params(kind,name,rest)
    pobj=O([("type","object"),("properties",props),("additionalProperties",False)])
    if req: pobj["required"]=req
    defs[f"{kind}.{name}"]=O([("description",f"Built-in {kind} foundry_apparatus:{name} (spec 003)."),("type","object"),
        ("required",["type"]+(["params"] if req else [])),
        ("properties",O([("type",{"enum":[f"foundry_apparatus:{name}",name]}),("params",pobj)]))])
def union(kind,base):
    names=[n for k,n,_ in entries if k==kind]
    return O([("description",f"A {kind}: built-in types are checked against their parameters; other namespaces (addons) only need a valid type."),
        ("allOf",[base]+[{"if":{"required":["type"],"properties":{"type":{"enum":[f"foundry_apparatus:{n}",n]}}},"then":{"$ref":f"#/$defs/{kind}.{n}"}} for n in names])])
defs['trigger_entry']=union('trigger',ref('typed_entry'))
defs['condition_entry']=union('condition',ref('typed_entry'))
defs['action_entry']=union('action',{"type":"object","required":["type"],"properties":O([("type",ref('vocabulary_type')),("params",{"type":"object"}),
    ("id",{"description":"Keeps a delayed step valid when actions are reordered; unique within its branch.","type":"string","pattern":"^[a-z0-9_]{1,32}$"}),
    ("delay",{"description":"Ticks before this action runs (pre-flight warns above runtime_defaults.maxDelayTicks).","$ref":C+"ticks"})]),"additionalProperties":False})
rule=defs['rule']['properties']
rule['trigger']={"$ref":"#/$defs/trigger_entry"}
rule['conditions']={"type":"array","items":{"$ref":"#/$defs/condition_entry"}}
rule['actions']={"type":"array","minItems":1,"items":{"$ref":"#/$defs/action_entry"}}
rule['else_actions']={"type":"array","items":{"$ref":"#/$defs/action_entry"}}
rule['cooldown_ticks']={"description":"Minimum ticks between two firings of this rule's trigger; the server's min_trigger_cooldown_ticks (default 2) is the floor.","type":"integer","minimum":0,"maximum":72000}
defs['interaction_viewer']=O([("description","How the rule shows on the recipe viewers' World Interactions page. Without it the page shows what the player does, the conditions they can see and what visibly happens; a rule that only changes variables is left out."),
    ("type","object"),("properties",O([
        ("hidden",{"description":"Never show this rule on the page.","type":"boolean","default":False}),
        ("title",{"description":"A title over the entry: a translation key or plain text.","type":"string"}),
        ("lines",{"description":"Lines of your own above the generated ones: translation keys or plain text.","type":"array","maxItems":8,"items":{"type":"string"}}),
        ("steps",{"description":"Action types to show even though they are hidden by default (variables, events, particles, sounds).","type":"array","items":ref('vocabulary_type')}),
        ("items",{"description":"Items shown as highlighted slots, for hover and recipe lookups.","type":"array","maxItems":8,"items":ref('identifier')})])),
    ("additionalProperties",False)])
rule['viewer']={"$ref":"#/$defs/interaction_viewer"}
node=defs['node']
node['properties']['cooldown_ticks']={"description":"Trigger nodes only: minimum ticks between two firings.","type":"integer","minimum":0,"maximum":72000}
node['properties']['viewer']={"description":"Trigger nodes only: how the rule this trigger starts shows on the World Interactions page.","$ref":"#/$defs/interaction_viewer"}
node['allOf']=[{"if":{"required":["kind","type"],"properties":{"kind":{"const":k},"type":{"enum":[f"foundry_apparatus:{n}",n]}}},"then":{"$ref":f"#/$defs/{k}.{n}"}} for k,n,_ in entries]
def restore(path,text):
    parent,key,node=None,None,defs
    for step in path:
        if isinstance(node,dict) and step in node or isinstance(node,list) and isinstance(step,int) and step<len(node):
            parent,key,node=node,step,node[step]
        else:
            return
    if isinstance(node,dict) and 'description' not in node and parent is not None:
        parent[key]=O([("description",text)]+list(node.items()))
for path,text in sorted(kept.items(),key=lambda e:len(e[0]),reverse=True): restore(path,text)
open(p,'w',encoding='utf-8',newline='\n').write(json.dumps(d,indent=2,ensure_ascii=False)+'\n')
print(len(entries), collections.Counter(e[0] for e in entries))
# Carrier rules for logic written inside a machine (machine.schema.json): a type a machine shape does not support is rejected.
CARR={'ALL':{'single_block','multiblock','item'},'PLACED':{'single_block','multiblock'},'MULTIBLOCK':{'multiblock'},'ITEM':{'item'}}
carrier_of={}
for m in re.finditer(r'\btrigger\("([a-z_]+)", (ALL|PLACED|MULTIBLOCK|ITEM)\b',body): carrier_of[('trigger',m.group(1))]=CARR[m.group(2)]
for m in re.finditer(r'\bgame\("([a-z_]+)", (?:true|false), (ALL|PLACED|MULTIBLOCK|ITEM)\b',body): carrier_of[('action',m.group(1))]=CARR[m.group(2)]
mp=root+'/schemas/v1/machine.schema.json'
md=json.load(open(mp,encoding='utf-8'),object_pairs_hook=O)
md['allOf']=[a for a in md['allOf'] if not a.get('$comment','').startswith('logic-carriers')]
def names(kind,carrier):
    out=[]
    for (k,n),cs in sorted(carrier_of.items()):
        if k==kind and carrier not in cs: out+= [f"foundry_apparatus:{n}",n]
    return out
for carrier in ('single_block','multiblock','item'):
    bt,ba=names('trigger',carrier),names('action',carrier)
    nt={"not":{"enum":bt}} if bt else {}
    na={"not":{"enum":ba}} if ba else {}
    act={"type":"array","items":{"properties":{"type":na}}} if ba else {}
    rule=O()
    if bt: rule['trigger']={"properties":{"type":nt}}
    if ba: rule['actions']=act; rule['else_actions']=act
    nodes=[]
    if bt: nodes.append({"if":{"properties":{"kind":{"const":"trigger"}},"required":["kind"]},"then":{"properties":{"type":nt}}})
    if ba: nodes.append({"if":{"properties":{"kind":{"const":"action"}},"required":["kind"]},"then":{"properties":{"type":na}}})
    if not rule: continue
    md['allOf'].append(O([("$comment",f"logic-carriers ({carrier}): triggers and actions a {carrier} machine cannot use (generated by tools/generate_logic_schema.py from the built-in vocabulary)."),
        ("if",{"required":["carrier"],"properties":{"carrier":{"required":["type"],"properties":{"type":{"const":carrier}}}}}),
        ("then",{"properties":{"logic":{"properties":O([("rules",{"type":"array","items":{"properties":rule}}),
            ("node_graph",{"properties":{"nodes":{"type":"array","items":{"allOf":nodes}}}})])}}})]))
open(mp,'w',encoding='utf-8',newline='\n').write(json.dumps(md,indent=2,ensure_ascii=False)+'\n')
print('carrier rules', len([a for a in md['allOf'] if a.get('$comment','').startswith('logic-carriers')]))
