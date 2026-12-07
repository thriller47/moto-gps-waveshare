"use strict";
const {test}=require("node:test");
const assert=require("node:assert/strict");
const fs=require("node:fs"),path=require("node:path");
test("replay web bridge exports every bound C function",()=>{
 const base=path.join(__dirname,"..","wasm");
 const cm=fs.readFileSync(path.join(base,"CMakeLists.txt"),"utf8");
 const cpp=fs.readFileSync(path.join(base,"replay_web.cpp"),"utf8");
 const player=fs.readFileSync(path.join(__dirname,"player.js"),"utf8");
 const suffixes=["batch_reset","batch_route","batch_sample",
  "batch_along_m","batch_lateral_m","batch_curve_offset_m",
  "batch_curve_along_m","batch_curve_lateral_m",
  "batch_c2_offset_m","batch_c2_along_m","batch_c2_lateral_m",
  "set_predictor_mode",
  "origin_lat","origin_lon","set_perspective","perspective_percent","extension_begin","extension_point","extension_capacity","set_perspective_adaptive"];
 for(const suffix of suffixes){
   const symbol="moto_web_replay_"+suffix;
   assert.ok(cpp.includes(symbol),"C++ definition missing: "+symbol);
   assert.ok(cm.includes("'_"+symbol+"'"),"Emscripten export missing: "+symbol);
   assert.ok(player.includes(symbol)||player.includes('"'+suffix+'"'),
     "JS bridge binding missing: "+symbol);
 }
 assert.match(player,/const optional=\(name,returnType,args\)=>/);
});

test("simulator exposes original, OFF and curve-only predictor modes",()=>{
 const html=fs.readFileSync(path.join(__dirname,"index.html"),"utf8");
 const js=fs.readFileSync(path.join(__dirname,"player.js"),"utf8");
 const cpp=fs.readFileSync(path.join(__dirname,"..","wasm","replay_web.cpp"),"utf8");
 const candidate=fs.readFileSync(path.join(__dirname,"..","wasm","replay_curve_predictor.hpp"),"utf8");
 const c2=fs.readFileSync(path.join(__dirname,"..","wasm","replay_curve_predictor_v2.hpp"),"utf8");
 for(const id of ['value="0"','value="1"','value="2"','value="3"','id="prediction-three"'])
   assert.ok(html.includes(id),id);
 assert.match(js,/predictorMode\(mode\)/);
 assert.match(js,/batchCurveOffset/);
 assert.match(candidate,/class ReplayCurvePredictor/);
 assert.match(c2,/class ReplayCurvePredictorV2/);
 assert.match(cpp,/replay_predictor_mode == 3/);
 assert.match(cpp,/replay_predictor_mode == 2/);
});

test("road-only perspective starts in original 2D",()=>{
 const html=fs.readFileSync(path.join(__dirname,"index.html"),"utf8");
 const player=fs.readFileSync(path.join(__dirname,"player.js"),"utf8");
 assert.match(html,/<select id="perspective"[^>]*disabled/);
 assert.match(html,/<option value="0" selected>0% · 2D/);
 assert.match(html,/<option value="200">200%/);
 assert.match(html,/<option value="225">225%/);
 assert.match(html,/<option value="250">250%/);
 assert.match(html,/id="perspective-minus"[^>]*disabled/);
 assert.match(html,/id="perspective-plus"[^>]*disabled/);
 assert.match(html,/id="perspective-flatten"[^>]*disabled/);
 assert.doesNotMatch(html,/id="perspective-flatten"[^>]*\bchecked\b/);
 assert.match(player,/ui\.perspective\.addEventListener\("change",changePerspective\)/);
 assert.match(player,/stepPerspective\(-1\)/);
 assert.match(player,/stepPerspective\(1\)/);
});

test("look-ahead defaults preserve original 550m and 24 point budget",()=>{
 const html=fs.readFileSync(path.join(__dirname,"index.html"),"utf8");
 assert.match(html,/<select id="lookahead" disabled>\s*<option value="0" selected>/);
 assert.match(html,/<select id="lookahead-budget" disabled>\s*<option value="24" selected>/);
 assert.match(html,/<option value="48">48/);
});

test("V4a loads matching versioned assets and gates optional look-ahead",()=>{
 const html=fs.readFileSync(path.join(__dirname,"index.html"),"utf8");
 const player=fs.readFileSync(path.join(__dirname,"player.js"),"utf8");
 const revision=player.match(/const ASSET_REVISION = "([^"]+)"/)[1];
 for(const script of ["trace_model","fallback_map","ring_alignment","heading_diagnostics","heading_stability","synthetic_scenarios","player"])
   assert.ok(html.includes(script+".js?v="+revision));
 assert.match(player,/locateFile:runtimeUrl/);
 assert.match(player,/script\.src=runtimeUrl\("moto-gps-device\.js"\)/);
 assert.ok(player.includes('typeof mod["_"+name]!=="function"'));
 assert.ok(player.includes('typeof model.routeExtension==="function"'));
 assert.match(player,/if\(extensionAvailable\)/);
});

test("V5 long look-ahead controls and WASM capacity agree",()=>{
 const html=fs.readFileSync(path.join(__dirname,"index.html"),"utf8");
 const js=fs.readFileSync(path.join(__dirname,"player.js"),"utf8");
 const model=fs.readFileSync(path.join(__dirname,"trace_model.js"),"utf8");
 const header=fs.readFileSync(path.join(__dirname,"../../../shared/nav_ui/include/moto_nav_ui.h"),"utf8");
 for(const pct of [100,150,200])assert.ok(html.includes('value="'+pct+'">+'+pct+'%'));
 assert.match(html,/<option value="96" disabled>/);
 assert.match(model,/MAX_DISPLAY_ROUTE_POINTS = 96/);
 assert.match(header,/#ifdef __EMSCRIPTEN__\s*#define MOTO_UI_ROUTE_POINT_CAPACITY 96\s*#else\s*#define MOTO_UI_ROUTE_POINT_CAPACITY 24/);
 assert.ok(js.includes("api.extensionCapacity?.()??48"));
});

test("V6 optional modes start off and expose intermediate budgets",()=>{
 const html=fs.readFileSync(path.join(__dirname,"index.html"),"utf8");
 for(const id of ["lookahead-simplify","perspective-adaptive"]){
   assert.match(html,new RegExp('id="'+id+'" type="checkbox" disabled'));
 }
 assert.ok(html.includes('value="32"'));assert.ok(html.includes('value="64"'));
});
