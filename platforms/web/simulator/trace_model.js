/* Moto Chat GPS: parsing e indice eventi del replay, senza dipendenze né rete.
 * Modulo UMD: utilizzabile dal browser e dai test Node.js.
 * I tracciati GPS reali non devono mai essere committati nel repository.
 */
(function (root, factory) {
  const model = factory();
  if (typeof module === "object" && module.exports) module.exports = model;
  if (root) root.MotoReplayModel = model;
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  "use strict";
  const SCHEMA = "moto-replay-v1";
  const MAX_EVENTS = 100000;
  const MAX_ROUTE_POINTS = 24;
  const MAX_DISPLAY_ROUTE_POINTS = 96; // WASM UI only; BLE stays 24
  const MAX_FULL_ROUTE_POINTS = 100000;
  const MAX_ROADS = 24;
  const MAX_ROAD_POINTS = 192;

  function finite(value, fallback = 0) {
    const n = Number(value);
    return Number.isFinite(n) ? n : fallback;
  }
  function position(p) {
    if (!Array.isArray(p) || p.length < 2) return null;
    const lat = finite(p[0], NaN), lon = finite(p[1], NaN);
    return Number.isFinite(lat) && Number.isFinite(lon) &&
      Math.abs(lat) <= 90 && Math.abs(lon) <= 180 ? [lat, lon] : null;
  }
  function routeFrom(event) {
    const points = Array.isArray(event.points) ? event.points
      .map(position).filter(Boolean).slice(0, MAX_ROUTE_POINTS) : [];
    if (points.length < 2) return null;
    return {
      origin: position(event.origin) || points[0], points,
      token: finite(event.route_token, 0),
      generation: finite(event.generation, 1)
    };
  }
  function routeKey(route) { return route.token + ":" + route.generation; }
  function distance(a,b) {
    return Math.hypot((b[0]-a[0])*111195,
      (b[1]-a[1])*111195*Math.cos((a[0]+b[0])*Math.PI/360));
  }
  function fullRouteFrom(event) {
    if(!Array.isArray(event.points)||event.points.length<2||
       event.points.length>MAX_FULL_ROUTE_POINTS||
       !Number.isInteger(event.route_token)||!Number.isInteger(event.generation))return null;
    const points=event.points.map(position);
    if(points.some(p=>!p))return null;
    const chain=new Float64Array(points.length);
    for(let i=1;i<points.length;i++){
      const segment=distance(points[i-1],points[i]);
      if(!Number.isFinite(segment)||segment>50000)return null;
      chain[i]=chain[i-1]+segment;
    }
    const declared=Number(event.total_shape_m);
    if(!(chain.at(-1)>0)||!Number.isFinite(declared)||declared<=0||
       Math.abs(chain.at(-1)-declared)>Math.max(10,declared*.01))return null;
    return {token:event.route_token,generation:event.generation,points,chain};
  }
  function matchOnSegment(p,a,b){
    const scale=111195*Math.cos(p[0]*Math.PI/180);
    const x=(a[1]-p[1])*scale,y=(a[0]-p[0])*111195;
    const dx=(b[1]-a[1])*scale,dy=(b[0]-a[0])*111195;
    const sq=dx*dx+dy*dy;
    const t=sq>1e-8?Math.max(0,Math.min(1,-(x*dx+y*dy)/sq)):0;
    return {t,gap:Math.hypot(x+t*dx,y+t*dy)};
  }
  function matches(point,full,lo,hi){
    const out=[];
    const {points,chain}=full;
    for(let i=0;i<points.length-1;i++){
      if(chain[i+1]<lo)continue;
      if(chain[i]>hi)break;
      const m=matchOnSegment(point,points[i],points[i+1]);
      const along=chain[i]+m.t*(chain[i+1]-chain[i]);
      if(m.gap<=1&&along>=lo&&along<=hi)out.push({i,t:m.t,along,gap:m.gap});
    }
    return out;
  }
  // Match BOTH ends of the recorded 550m local window, using the recorded
  // progress as a disambiguator. Never join a different route, an older leg
  // of a loop, or a full route not yet present at the frame's timestamp.
  function matchRouteWindow(route,full,progress){
    if(!route||!full||routeKey(route)!==routeKey(full)||
       !Number.isFinite(progress)||progress<0)return null;
    const total=full.chain.at(-1);
    const starts=matches(route.points[0],full,Math.max(0,progress-150),progress+150);
    const candidates=[];
    for(const start of starts){
      // Android measures 550m in a local tangent plane using 111320m/deg.
      // Route progress uses 111195m/deg. Allow small projection/rounding drift.
      const expected=Math.min(total,start.along+550*111195/111320);
      for(const end of matches(route.points.at(-1),full,
          Math.max(start.along,expected-4),expected+4)){
        candidates.push({start,end,score:Math.abs(start.along-progress)+
          Math.abs(end.along-expected)+start.gap+end.gap});
      }
    }
    candidates.sort((a,b)=>a.score-b.score);
    const best=candidates[0];
    if(!best||candidates.some(c=>c.score<=best.score+3&&
       Math.abs(c.end.along-best.end.along)>4))return null;
    return {full,end:best.end};
  }
  // V6: simplify ONLY the distant suffix. Greedily group at most 32
  // consecutive segments, allowing 1.2..4m deviation with distance.
  // Check monotone chord progress AND path excess to protect hairpins,
  // even when a reversal is almost collinear. All retained points are
  // original vertices (or the requested endpoint on a real segment).
  function simplifySuffix(raw,anchor,startAlong,requested){
    if(raw.length<2)return raw;
    const all=[{p:anchor,along:startAlong},...raw], kept=[];
    const scale=111195*Math.cos(anchor[0]*Math.PI/180);
    const xy=all.map(v=>[(v.p[1]-anchor[1])*scale,(v.p[0]-anchor[0])*111195]);
    function fits(i,j){
      const [ax,ay]=xy[i],[bx,by]=xy[j],dx=bx-ax,dy=by-ay;
      const chord=Math.hypot(dx,dy),sq=chord*chord;
      const tolerance=1.2+2.8*Math.max(0,Math.min(1,(all[i].along-startAlong)/Math.max(1,requested)));
      if(chord<0.03||all[j].along-all[i].along-chord>2*tolerance)return false;
      let previous=0;
      for(let k=i+1;k<j;k++){
        const x=xy[k][0]-ax,y=xy[k][1]-ay;
        const t=(x*dx+y*dy)/sq;
        // Reject backtracking or points beyond the ends of the chord.
        if(t<0||t>1||t+1e-8<previous)return false;
        if(Math.hypot(x-t*dx,y-t*dy)>tolerance)return false;
        previous=t;
      }
      return true;
    }
    for(let i=0;i<all.length-1;){
      let j=i+1;
      while(j+1<all.length&&j-i<32&&fits(i,j+1))j++;
      kept.push(all[j]);i=j;
    }
    return kept;
  }
  // Preserve the recorded local window and append only a contiguous suffix.
  // In exact mode stop at the point budget; in simplified mode first
  // reduce the suffix under conservative geometric error constraints.
  function routeExtension(route,match,percent,budget,simplify=false){
    const requested=[25,50,75,100,150,200].includes(percent)?550*percent/100:0;
    const result={points:[],requested,added:0,status:requested?"unavailable":"off"};
    if(!requested||!route||!match)return result;
    budget=[24,32,48,64,MAX_DISPLAY_ROUTE_POINTS].includes(budget)?budget:MAX_ROUTE_POINTS;
    const {full,end}=match;
    const target=Math.min(full.chain.at(-1),end.along+requested);
    let last=end.along;
    const raw=[], room=Math.max(0,budget-route.points.length);
    // Bound preprocessing even for malformed, extremely dense recordings.
    const rawLimit=simplify?8192:room;
    for(let i=end.i+1;i<full.points.length&&last<target-0.03;i++){
      if(full.chain[i]<=last+0.03)continue;
      if(raw.length>=rawLimit){result.status="budget";break;}
      const stop=Math.min(target,full.chain[i]);
      const t=(stop-full.chain[i-1])/(full.chain[i]-full.chain[i-1]);
      const p=full.points[i-1],q=full.points[i];
      raw.push({p:t>=1?q:[p[0]+t*(q[0]-p[0]),p[1]+t*(q[1]-p[1])],along:stop});
      last=stop;
    }
    const selected=simplify?simplifySuffix(raw,route.points.at(-1),end.along,requested):raw;
    const used=selected.slice(0,room);
    result.points=used.map(v=>v.p);
    result.added=Math.max(0,(used.at(-1)?.along??end.along)-end.along);
    result.rawCount=raw.length;
    result.simplified=simplify;
    if(selected.length>room)result.status="budget";
    if(result.status!=="budget")result.status=target<end.along+requested-.03?"destination":"complete";
    return result;
  }
  function sceneFrom(event) {
    const roads = [];
    let remaining = MAX_ROAD_POINTS;
    for (const road of (Array.isArray(event.roads) ? event.roads : []).slice(0, MAX_ROADS)) {
      if (remaining < 2) break;
      const points = (Array.isArray(road.points) ? road.points : [])
        .map(position).filter(Boolean).slice(0, remaining);
      if (points.length < 2) continue;
      roads.push({points, clazz: finite(road.road_class ?? road.class, 3)});
      remaining -= points.length;
    }
    return {revision: finite(event.revision), roads, points: MAX_ROAD_POINTS - remaining};
  }
  function readRecords(source) {
    if (typeof source !== "string" || !source.trim()) throw Error("Tracciato vuoto");
    const input = source.trim();
    let records;
    if (input.startsWith("[") || input.startsWith("{")) {
      try {
        const json = JSON.parse(input);
        if (Array.isArray(json)) records = json;
        else if (json && Array.isArray(json.events)) {
          if (json.schema && json.schema !== SCHEMA) throw Error("Schema non supportato: " + json.schema);
          records = json.events;
        } else if (!input.includes("\n")) throw Error("Formato JSON senza eventi");
      } catch (error) {
        if (!input.includes("\n") || error.message.startsWith("Schema")) throw error;
      }
    }
    if (!records) records = input.split(/\r?\n/).filter(line => line.trim()).map((line, i) => {
      try { return JSON.parse(line); }
      catch { throw Error("JSONL non valido alla riga " + (i + 1)); }
    });
    if (!Array.isArray(records) || records.length > MAX_EVENTS) {
      throw Error("Numero di eventi non valido (max " + MAX_EVENTS + ")");
    }
    return records.map((record, original) => ({...record, original}))
      .sort((a,b) => finite(a.t_ms) - finite(b.t_ms) || a.original - b.original);
  }
  function findFrameAtOrAfter(frames, t) {
    if (!frames.length) return -1;
    let lo = 0, hi = frames.length - 1;
    while (lo < hi) {
      const mid = (lo + hi) >>> 1;
      if (frames[mid].t < t) lo = mid + 1;
      else hi = mid;
    }
    return lo;
  }
  // Android may re-send identical BLE route/scene packets hundreds of times.
  // Reuse the immutable geometry object when content is unchanged, so the
  // WASM renderer does not reset route smoothing or rebuild LVGL polylines.
  function samePoint(a,b) {
    return a[0] === b[0] && a[1] === b[1];
  }
  function samePoints(a,b) {
    return a.length === b.length && a.every((p,i)=>samePoint(p,b[i]));
  }
  function sameRoute(a,b) {
    return a && b && a.token===b.token && a.generation===b.generation &&
      samePoint(a.origin,b.origin) && samePoints(a.points,b.points);
  }
  function sameScene(a,b) {
    return a && b && a.revision===b.revision &&
      a.roads.length===b.roads.length && a.roads.every((road,i)=>
        road.clazz===b.roads[i].clazz &&
        samePoints(road.points,b.roads[i].points));
  }
  // A replay can contain several UI snapshots for every real GPS fix.
  // Smooth between DISTINCT fixes, not neighbouring UI snapshots, otherwise
  // repeated coordinates make the map freeze and leap once per GPS second.
  // Precompute spans once: per-frame playback must stay O(1).
  function buildMotionSpans(frames) {
    const spans = new Array(frames.length).fill(null);
    const gapReasons = new Array(frames.length).fill("end");
    const sameFix = (a,b) => a.route===b.route &&
      a.snapshot.state===b.snapshot.state &&
      finite(a.snapshot.lat, NaN)===finite(b.snapshot.lat, NaN) &&
      finite(a.snapshot.lon, NaN)===finite(b.snapshot.lon, NaN);
    for (let first=0;first<frames.length;) {
      let end=first+1;
      while(end<frames.length && sameFix(frames[first],frames[end])) end++;
      const a=frames[first],b=frames[end];
      // Classify the reason once per group of repeated positions. Playback
      // remains O(1) per RAF, even for large Android recordings.
      let reason = "end";
      if (!a.route) reason = "no-route";
      else if (a.snapshot.state!=="navigating" ||
               (b && b.snapshot.state!=="navigating")) reason = "state";
      else if (b && a.route!==b.route) reason = "reroute";
      else if (b) {
        const dt=b.t-a.t;
        const lat=finite(a.snapshot.lat),lat2=finite(b.snapshot.lat);
        const lon=finite(a.snapshot.lon),lon2=finite(b.snapshot.lon);
        const meters=Math.hypot((lat2-lat)*111195,
          (lon2-lon)*111195*Math.cos(lat*Math.PI/180));
        if (dt<70 || dt>3000) reason = "gap";
        else if (meters>100) reason = "jump";
        else if (meters===0) reason = "stationary";
        else {
          reason = "";
          for(let i=first;i<end;i++)spans[i]={from:first,to:end};
        }
      }
      for(let i=first;i<end;i++)gapReasons[i]=reason;
      first=end;
    }
    // Metadata is not an array element, preserving legacy tests/consumers.
    Object.defineProperty(spans,"gapReasons",{value:gapReasons});
    return spans;
  }
  function interpolateMotion(frames, spans, index, target) {
    const span=spans[index];
    if (!span) return null;
    const a=frames[span.from],b=frames[span.to];
    const u=Math.max(0,Math.min(1,(target-a.t)/(b.t-a.t)));
    if (u<=0.001 || u>=0.999) return null;
    const sa=a.snapshot,sb=b.snapshot;
    const lerp=(x,y)=>x+(y-x)*u;
    const h0=finite(sa.heading_deg),h1=finite(sb.heading_deg);
    const dh=((h1-h0+540)%360)-180;
    return {
      lat:lerp(finite(sa.lat),finite(sb.lat)),
      lon:lerp(finite(sa.lon),finite(sb.lon)),
      heading_deg:(h0+u*dh+360)%360,
      speed_mps:lerp(finite(sa.speed_mps),finite(sb.speed_mps))
    };
  }
  // Reasons for invalid interpolation, never an instruction to
  // extrapolate through a reroute, GPS dropout or physically implausible jump.
  function motionGapReason(spans, index, target, frames) {
    if (!spans[index]) return spans.gapReasons?.[index] || "unknown";
    const span=spans[index];
    const a=frames[span.from],b=frames[span.to];
    const u=(target-a.t)/(b.t-a.t);
    return u<=0.001||u>=0.999 ? "boundary" : "unknown";
  }
  function parse(source) {
    const records = readRecords(source);
    const counts = {fix:0, route:0, scene:0, snapshot:0, waypoint:0};
    let route = null, scene = null, routeId = null, lastManeuver = null;
    let arrived = false, metadata = null;
    let fullRoute = null, matchedRoute = null, matchedFull = null, matchedWindow = null;
    const frames = [], events = [];
    const mark = (kind, t, label) => events.push({kind, t, label});
    for (const e of records) {
      if (!e || typeof e !== "object" || Array.isArray(e)) continue;
      if (e.schema && e.schema !== SCHEMA) throw Error("Schema non supportato: " + e.schema);
      const t = Math.max(0, finite(e.t_ms));
      if (e.type === "meta" && metadata === null) metadata = e;
      if (Object.hasOwn(counts, e.type)) counts[e.type]++;
      if (e.type === "route_full") {
        fullRoute=fullRouteFrom(e);
      } else if (e.type === "route") {
        const next = routeFrom(e);
        if (!next) continue;
        const id = String(next.token) + ":" + String(next.generation);
        if (id !== routeId) {
          mark(routeId === null ? "start" : "reroute", t,
            routeId === null ? "Avvio della rotta" : "Cambio rotta (token BLE)");
          routeId = id;
        }
        if (!sameRoute(route,next)) route = next;
      } else if (e.type === "scene") {
        const next = sceneFrom(e);
        if (!sameScene(scene,next)) scene = next;
      } else if (e.type === "waypoint") {
        mark("waypoint", t, "Tappa " + finite(e.reached) + "/" + finite(e.total) + " raggiunta");
      } else if (e.type === "snapshot") {
        if (!position([e.lat, e.lon])) continue;
        const maneuver = String(e.maneuver || "unknown");
        if (maneuver === "roundabout" && lastManeuver !== "roundabout") {
          mark("roundabout", t, "Inizio guida rotatoria");
        }
        if (e.state === "arrived" && !arrived) {
          mark("arrived", t, "Arrivo finale"); arrived = true;
        }
        lastManeuver = maneuver;
        const compatible=route&&fullRoute&&routeKey(route)===routeKey(fullRoute)&&
          e.route_token===route.token&&e.generation===route.generation;
        if(!compatible){
          matchedRoute=matchedFull=matchedWindow=null;
        }else if(matchedRoute!==route||matchedFull!==fullRoute){
          matchedRoute=route;matchedFull=fullRoute;
          matchedWindow=matchRouteWindow(route,fullRoute,Number(e.progress_m));
        }
        frames.push({t, snapshot:e, route, scene, extensionMatch:compatible?matchedWindow:null});
      }
    }
    if (!frames.length) throw Error("Nessuno snapshot con coordinate valide");
    events.forEach(e => { e.frameIndex = findFrameAtOrAfter(frames, e.t); });
    return {frames, events, counts, metadata,
      durationMs: frames.at(-1).t - frames[0].t,
      firstMs: frames[0].t, lastMs: frames.at(-1).t};
  }
  return {parse, findFrameAtOrAfter, finite, position, routeFrom, sceneFrom,
    buildMotionSpans, interpolateMotion, motionGapReason, routeExtension};
});
