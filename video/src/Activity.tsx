import type { CSSProperties } from "react";
import { Easing, interpolate, interpolateColors } from "remotion";

export const ocean = {
  bg: "#0C1B25", panel: "#183441", ink: "#F4FCFF", quiet: "#BBD4DF", mint: "#36EDD6",
  track: "#284653", series: ["#1DE8CF", "#54A9FF", "#FF9F91"],
};
export const row: CSSProperties = { display: "flex", alignItems: "center", justifyContent: "space-between" };
export const center: CSSProperties = { display: "flex", alignItems: "center", justifyContent: "center" };
export const progress = (frame: number, start: number, duration = 20) =>
  interpolate(frame, [start, start + duration], [0, 1], {
    easing: Easing.bezier(.2, .7, .2, 1), extrapolateLeft: "clamp", extrapolateRight: "clamp",
  });
export const smooth = (f: number, start: number, length: number) =>
  interpolate(f, [start,start+length], [0,1], {
    easing: Easing.bezier(.58,0,.28,1), extrapolateLeft: "clamp", extrapolateRight: "clamp",
  });
export const inspectZoom = (f: number) => smooth(f,335,38) - smooth(f,418,35);

export function Tabs({labels, position}: {labels: string[]; position: number}) {
  return <div style={{...row, background: "#102935", padding: 4, borderRadius: 17, boxShadow: "inset 0 0 0 1px #29434D"}}>
    <div style={{...row, position: "relative", width: "100%", height: 42}}>
      <div style={{position: "absolute", inset: "0 auto 0 0", width: `${100 / labels.length}%`,
        transform: `translateX(${position * 100}%)`, borderRadius: 14, background: ocean.panel, boxShadow: `inset 0 0 0 1px ${ocean.mint}`}} />
      {labels.map((label, i) => <div key={label} style={{position: "relative", flex: 1, textAlign: "center",
        color: interpolateColors(Math.min(1,Math.abs(position-i)),[0,1],[ocean.mint,ocean.quiet]), fontSize: 17, fontWeight: 600}}>{label}</div>)}
    </div>
  </div>;
}

export function Meter({fraction, color = ocean.mint}: {fraction: number; color?: string}) {
  return <div style={{background: ocean.track, borderRadius: 8, height: 7, margin: "11px 0 7px"}}>
    <div style={{background: color, height: "100%", borderRadius: 8, transformOrigin: "left", transform: `scaleX(${fraction})`}} />
  </div>;
}

// Hours 07–21. Each bucket holds Social, Work and Video minutes; derive every total from the same data.
const saturday = [[5,0,0],[8,4,0],[3,8,0],[2,3,0],[4,5,0],[9,2,12],[2,6,0],[1,8,0],[3,2,0],[2,0,0],[5,1,2],[7,0,5],[4,0,6],[5,0,3],[3,0,0]];
const friday = [[4,2,0],[2,8,0],[2,13,0],[4,4,0],[6,9,0],[3,2,2],[8,4,0],[3,17,0],[6,4,0],[5,16,1],[10,3,0],[8,0,18],[5,0,11],[14,0,18],[4,0,6]];
const sum = (ns: number[]) => ns.reduce((a,b) => a+b, 0);
const totals = (bins: number[][]) => ocean.series.map((_, i) => sum(bins.map(bin => bin[i])));
const week = [[39,12,32],[92,49,35],[41,57,19],[56,83,47],[41,56,31],totals(friday),totals(saturday)];
const days = ["Sun","Mon","Tue","Wed","Thu","Fri","Sat"];
const time = (n: number) => n < 60 ? `${n}m` : `${Math.floor(n/60)}h ${n%60}m`;
export const home = {previous: 168, next: 240, week: 312, inspect: 383};

function Bars({bins, labels, height, pick, appear, dim = 0}: {
  bins: number[][]; labels: string[]; height: number; pick: number; appear: number; dim?: number;
}) {
  return <div style={{display: "flex", height: 192, alignItems: "end", gap: bins.length === 7 ? 17 : 9, opacity: Math.min(1,appear*3)}}>
    {[0,1,2,3].map(i => <div key={i} style={{position: "absolute", left: 0, right: 0, bottom: 27+i*51,
      borderTop: `1px ${i ? "dashed #223947" : "solid #365462"}`}}/>)}
    {bins.map((bin, i) => {
      const emphasis = Math.max(0, 1 - Math.abs(i - pick));
      const stagger = i / bins.length * .32;
      const rise = Math.max(0,(appear-stagger)/(1-stagger));
      return <div key={labels[i]} style={{flex: 1, textAlign: "center", color: emphasis > .5 ? ocean.ink : ocean.quiet}}>
        <div style={{height: 160, display: "flex", flexDirection: "column-reverse", gap: 1,
          opacity: 1 - (.14 + .51*dim)*(1-emphasis), transformOrigin: "bottom", transform: `scaleY(${rise})`}}>
          {bin.map((v,j) => <div key={j} style={{background: ocean.series[j], height: v * 154 / height,
            display: v === 0 ? "none" : "block", borderRadius: 3}} />)}
        </div>
        <div style={{fontSize: 14, marginTop: 8, fontWeight: emphasis > .5 ? 700 : 400}}>{labels[i]}</div>
      </div>;
    })}
  </div>;
}

export function Activity({frame: f}: {frame: number}) {
  const back = smooth(f, home.previous, 31) - smooth(f, home.next, 31);
  const weekly = smooth(f, home.week, 31);
  const reveal = progress(f, 74, 49);
  const inspect = progress(f, home.inspect, 13);
  const spotlight = inspectZoom(f);
  const bubble = inspect * (1-progress(f,425,15));
  const isWeek = f >= home.week+10;
  const prev = f >= home.previous+7 && f < home.next+7;
  const change = Math.max(...[home.previous,home.next,home.week].filter(t => f >= t), -100);
  const slide = f-change-(change === home.week ? 10 : 7);
  const dateMotion = slide < 0 ? -smooth(slide,-7,7) : 1-progress(slide,0,15);
  const bins = saturday.map((bin,i) => bin.map((v,j) => v + back * (friday[i][j] - v)));
  const parts = totals(bins).map((v,i) => Math.round(reveal * (v + weekly * (totals(week)[i] - v))));
  const total = sum(parts);
  const peak = isWeek ? (inspect > .5 ? 2 : 5) : prev ? 13 : 5;
  const labels = isWeek ? days : bins.map((_,i) => String(i+7).padStart(2,"0"));
  const detail = isWeek ? week[peak] : bins[peak];
  const date = isWeek ? "Sun, 9 Jun – Sat, 15 Jun 2024" : prev ? "Fri, 14 Jun 2024" : "Sat, 15 Jun 2024";
  const stats = (a: number,b: number,d: number) => Math.round(reveal * (a + (b-a)*back + (d-a)*weekly));
  return <>
    <div style={{...row, height: 60, opacity: 1-spotlight}}>
      <div style={{fontSize: 29, fontWeight: 600}}>Home</div>
      <div style={{width: 306}}><Tabs labels={["Daily","Weekly"]} position={weekly}/></div>
    </div>
    <div style={{display: "grid", gridTemplateColumns: "532px 1fr", gap: 42, marginTop: 14}}>
      <div>
        <div style={{...row, height: 36, fontSize: 19, color: ocean.quiet}}>
          <span style={{fontSize: 36, paddingLeft: 8}}>‹</span>
          <span style={{opacity: 1-Math.abs(dateMotion), transform: `translateX(${dateMotion*(change===home.previous ? -38 : 38)}px)`}}>{date}</span>
          <span style={{fontSize: 36, paddingRight: 8, opacity: prev ? 1 : .32}}>›</span>
        </div>
        <div style={{...row, height: 85}}>
          <div style={{fontSize: 61, fontWeight: 500, letterSpacing: -2}}>{time(total)}</div>
          <div style={{textAlign: "right", lineHeight: 1.45, fontSize: 17, opacity: reveal}}>
            <div style={{color: ocean.quiet}}>{inspect > .5 ? "Selected" : "Peak"} {isWeek ? "day" : "hour"}</div>
            {labels[peak]}{!isWeek && ":00"} · {time(Math.round(sum(detail)))}
          </div>
        </div>
        <div style={{display: "flex", gap: 14, fontSize: 16, color: ocean.quiet}}>
          <span>{stats(28,42,204)} unlocks</span>·<span>{stats(61,89,476)} opens</span>·<span>0 blocks</span>
        </div>
        <div style={{position: "relative", marginTop: 23, height: 192}}>
          <Bars bins={isWeek ? week : bins} labels={labels} height={isWeek ? 240 : 27+7*back}
            pick={isWeek ? 5-3*inspect : 5+8*back} dim={bubble}
            appear={isWeek ? progress(f,home.week+10,26) : reveal*(1-smooth(f,home.week,10))}/>
          {bubble > 0 && <div style={{position: "absolute", left: 233, bottom: 75, opacity: bubble,
            transformOrigin: "left bottom", transform: `translateX(${12*(1-bubble)}px) scale(${.94+.06*bubble})`,
            background: ocean.ink, color: ocean.bg, padding: "11px 15px", width: 124,
            borderRadius: 15, fontSize: 15, lineHeight: 1.5}}>
            <div style={{position: "absolute", left: -5, bottom: 18, width: 12, height: 12, transform: "rotate(45deg)", background: ocean.ink}}/>
            <b>Tue · {time(sum(week[2]))}</b>
            {[1,0,2].map(i => <div key={i} style={{...row,gap: 7}}>
              <span style={{background: ocean.series[i], width: 9, height: 9, borderRadius: 3}}/>
              <span style={{flex: 1}}>{["Social","Work","Video"][i]}</span>{time(week[2][i])}
            </div>)}
          </div>}
        </div>
      </div>
      <div style={{borderLeft: `1px solid ${ocean.track}`, paddingLeft: 32, opacity: 1-spotlight}}>
        <div style={{...row, height: 40, fontSize: 22, fontWeight: 600}}>Most used
          <span style={{border: "1px solid #658793", padding: "7px 15px", borderRadius: 12, fontSize: 14, fontWeight: 400, color: ocean.quiet}}>Search apps</span>
        </div>
        {["Social","Work","Video"].map((name,i) => {
          const fraction = parts[i]/Math.max(total,1);
          const enter = progress(f,78+5*i,25);
          return <div key={name} style={{marginTop: 26, opacity: enter, transform: `translateY(${(1-enter)*14}px)`}}>
            <div style={{...row,fontSize: 21,fontWeight: 500,gap: 10}}>
              <span style={{width: 12,height: 12,borderRadius: 4,background: ocean.series[i]}}/>
              <span style={{flex: 1}}>{name}</span>{time(parts[i])}</div>
            <Meter fraction={fraction*reveal} color={ocean.series[i]}/>
            <div style={{fontSize: 15,color: ocean.quiet}}>{Math.round(fraction*100)}% of {isWeek ? "week" : prev ? "day" : "today"}</div>
          </div>;
        })}
      </div>
    </div>
  </>;
}
