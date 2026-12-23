import type { CSSProperties } from "react";
import { interpolateColors } from "remotion";
import { center, Meter, ocean, progress, row, smooth, Tabs } from "./Activity";

export const edit = {open: 524, select: 577, four: 614, five: 638, save: 682};
export const timer = {resume: 833, pause: 964, relax: 1028};
const outline = "1px solid #658793";
const button: CSSProperties = {...center, height: 49, padding: "0 24px", fontWeight: 600, fontSize: 17, borderRadius: 30};
const primary: CSSProperties = {...button, color: ocean.bg, background: ocean.mint};

function LimitEditor({frame: f}: {frame: number}) {
  const open = progress(f, edit.open, 21) - smooth(f, edit.save, 16);
  const typing = smooth(f, edit.select, 21);
  const value = f < edit.four ? "60" : f < edit.five ? "4" : "45";
  const save = smooth(f,edit.save-6,6)-progress(f,edit.save,10);
  return <div style={{position: "absolute", inset: 0, background: "#010C1599", opacity: open, backdropFilter: `blur(${open*5}px)`}}>
    <div style={{position: "absolute", left: 252, top: 51, width: 456, height: 438, boxSizing: "border-box",
      background: ocean.panel, padding: 26, borderRadius: 28, boxShadow: "inset 0 1px 0 #42616C, 0 18px 48px #020F1B44",
      transform: `translate(${-152*typing}px,${28*(1-open)}px) scale(${.92+.08*open})`}}>
      <div style={{fontSize: 27, fontWeight: 600}}>Messages</div>
      <div style={{display: "flex", gap: 10, margin: "17px 0 21px"}}>
        {["None","Daily","Block"].map(label => <div key={label} style={{...button, height: 37, fontSize: 16,
          padding: "0 19px", borderRadius: 10, border: outline, ...(label === "Daily" ? {background: "#22575D", color: ocean.mint} : {})}}>{label}</div>)}
      </div>
      <div style={{position: "relative", padding: "11px 15px", borderRadius: 12, fontSize: 23, border: typing ? `2px solid ${ocean.mint}` : outline}}>
        <span style={{position: "absolute", left: 10, top: -12, background: ocean.panel, padding: "0 5px", color: typing ? ocean.mint : ocean.quiet, fontSize: 15}}>Minutes (1–1440)</span>
        <span style={{background: typing && f < edit.four ? "#217579" : "transparent", borderRight: typing ? `2px solid ${ocean.mint}` : "none"}}>{value}</span>
      </div>
      <div style={{...row, margin: "19px 0", fontSize: 16}}>Exclude from reports and timed budgets
        <div style={{padding: 4, border: outline, borderRadius: 13, width: 35}}><div style={{width: 14, height: 14, background: ocean.quiet, borderRadius: 12}} /></div>
      </div>
      <div style={{fontWeight: 600}}>Category</div>
      {["Unassigned","Social"].map(label => <div key={label} style={{display: "flex", gap: 10, alignItems: "center", marginTop: 10}}>
        <div style={{width: 10, height: 10, borderRadius: "50%", border: `2px solid ${label === "Social" ? ocean.mint : ocean.quiet}`,
          padding: 3, background: label === "Social" ? ocean.mint : "transparent", backgroundClip: "content-box"}}/>{label}</div>)}
      <div style={{position: "absolute", bottom: 18, right: 24, display: "flex", alignItems: "center", gap: 26, fontWeight: 600}}>
        Cancel <span style={{...primary, height: 42, transform: `scale(${1-save*.09})`}}>Save</span>
      </div>
    </div>
    <div style={{position: "absolute", left: 584, top: 112, display: "grid", gridTemplateColumns: "repeat(3, 84px)", gap: 10,
      opacity: typing, transform: `translateY(${32*(1-typing)}px)`}}>
      {["1","2","3","4","5","6","7","8","9","","0","⌫"].map((n,i) => {
        const press = n === "4" ? edit.four : n === "5" ? edit.five : -1;
        const down = smooth(f,press-4,4)-progress(f,press+2,10);
        const enter = progress(f,edit.select+6+Math.floor(i/3)*3,14);
        return <div key={n} style={{...center, height: 70, color: interpolateColors(down,[0,1],[ocean.ink,ocean.bg]), fontSize: 27, borderRadius: 22,
          background: n ? interpolateColors(down,[0,1],[ocean.panel,ocean.mint]) : "transparent", opacity: enter,
          transform: `translateY(${16*(1-enter)}px) scale(${1-.1*down})`}}>{n}</div>;
      })}
    </div>
  </div>;
}

export function Budgets({frame: f}: {frame: number}) {
  const saved = smooth(f,edit.save+9,29);
  const limit = Math.round(60-15*saved);
  const confirm = progress(f, edit.save+15,12)-smooth(f,edit.save+57,18);
  return <>
    <div style={{...row, height: 60}}>
      <div style={{fontSize: 29,fontWeight: 600}}>Budgets</div>
      <div style={{width: 620}}><Tabs labels={["Active","Categories","Apps","Presets","Schedule"]} position={0}/></div>
    </div>
    <div style={{...row, margin: "14px 0 12px", gap: 12}}>
      <span style={primary}>Category limit</span>
      <span style={{...button, background: ocean.panel}}>App limit</span>
      <span style={{marginLeft: "auto", fontSize: 16, color: ocean.quiet, width: 246, padding: "12px 18px", border: outline, borderRadius: 16}}>Search active limits</span>
    </div>
    <div style={{fontSize: 22, fontWeight: 600}}>Apps</div>
    {[{name: "Messages", group: "Social", used: 32, limit, color: ocean.mint},
      {name: "Player", group: "Video", used: 24, limit: 50, color: ocean.series[2]}].map(app =>
      <div key={app.name} style={{padding: "13px 22px", borderRadius: 21, background: `${app.color}14`, marginTop: 12,
        boxShadow: app.group==="Social" ? `inset 0 0 0 1.5px rgba(54,237,214,${.75*confirm})` : "none"}}>
        <div style={{...row, gap: 14}}>
          <div style={{...center, width: 46, height: 46, borderRadius: 16, background: app.color}}>
            {app.group === "Social" ? <div style={{...center, background: ocean.bg, width: 27, height: 21, borderRadius: 8, position: "relative"}}>
              <span style={{width: 14, height: 4, borderTop: `2px solid ${app.color}`, borderBottom: `2px solid ${app.color}`}}/>
              <span style={{position: "absolute", left: 4, bottom: -4, borderRight: "7px solid transparent", borderTop: `7px solid ${ocean.bg}`}}/>
            </div> : <div style={{marginLeft: 4, border: "11px solid transparent", borderLeft: `17px solid ${ocean.bg}`, borderRight: 0}}/>}
          </div>
          <div style={{flex: 1, fontSize: 20, fontWeight: 600}}>{app.name}<div style={{fontSize: 15, fontWeight: 400, color: ocean.quiet}}>{app.group}</div></div>
          {app.group==="Social" && <span style={{opacity: confirm, transform: `scale(${.7+.3*confirm})`, color: ocean.mint, fontSize: 22}}>✓</span>}
          <span style={{fontSize: 21, color: ocean.mint, fontWeight: 600}}>{app.limit} min/day</span>
        </div>
        <Meter fraction={app.used/(app.group==="Social" ? 60-15*saved : app.limit)}/>
        <div style={{...row,fontSize: 15, color: ocean.quiet}}>{app.used}m used<span>{app.limit}m limit</span></div>
      </div>)}
  </>;
}

const clock = (seconds: number) => `00:${String(Math.floor(seconds/60)).padStart(2,"0")}:${String(seconds%60).padStart(2,"0")}`;
const startTime = 1498;
const elapsed = (f: number) => startTime + Math.floor(Math.max(0, Math.min(timer.pause,f) - timer.resume)/60);
const expanded = (f: number) => smooth(f,timer.resume,24) - smooth(f,timer.pause,23);

export function Focus({frame: f}: {frame: number}) {
  const mode = smooth(f,timer.relax,22);
  const relax = mode >= .5;
  const seconds = elapsed(f);
  const tone = interpolateColors(mode,[0,1],[ocean.mint,"#FFD25C"]);
  return <>
    <div style={{...row, height: 60}}>
      <div style={{fontSize: 29,fontWeight: 600}}>Focus</div>
      <div style={{width: 306}}><Tabs labels={["Focus","Relax"]} position={progress(f,timer.relax,16)}/></div>
    </div>
    <div style={{display: "grid", gridTemplateColumns: "536px 1fr", gap: 40, marginTop: 33}}>
      <div style={{background: interpolateColors(mode,[0,1],["#103037","#222D29"]), borderRadius: 30, textAlign: "center", padding: "29px 28px"}}>
        <div style={{fontSize: 21, fontWeight: 600, opacity: Math.abs(1-2*mode)}}>{relax ? "Ready to relax" : "Paused"}</div>
        <div style={{font: "76px/1.45 Consolas, monospace", color: tone, visibility: expanded(f)>0 ? "hidden" : "visible"}}>{clock(seconds)}</div>
        <div style={{fontSize: 20}}>Available {clock(seconds)}</div>
        <div style={{height: 25, opacity: mode}}><Meter fraction={progress(f,timer.relax+8,28)} color={tone}/></div>
        <div style={{...row, gap: 14, marginTop: 15}}>
          <div style={{...primary, flex: 1, background: tone}}>{relax ? "Start" : "Resume"}</div>
          <div style={{...button, flex: 1, border: outline}}>{relax ? "To Focus" : "To Relax"}</div>
        </div>
      </div>
      <div style={{alignSelf: "center"}}>
        <div style={{fontWeight: 500, fontSize: 26, lineHeight: 1.28}}>Each minute of <span style={{color: ocean.mint}}>Focus</span> adds one minute of <span style={{color: "#FFD25C"}}>Relax.</span></div>
        <div style={{fontSize: 17, lineHeight: 1.48, color: ocean.quiet, marginTop: 20}}>Both timers keep running with the screen off. Switching pauses the timer.</div>
        <div style={{fontSize: 16, lineHeight: 1.4, color: ocean.quiet, marginTop: 14}}>Background alerts may be delayed by Android.</div>
      </div>
    </div>
  </>;
}

export function Overlay({frame: f}: {frame: number}) {
  if (f >= edit.open && f < edit.save+16) return <LimitEditor frame={f}/>;
  const running = expanded(f);
  if (!running) return null;
  const seconds = elapsed(f);
  const roll = seconds===startTime ? 1 : smooth(f,timer.resume+(seconds-startTime)*60,10);
  return <div style={{...center, position: "absolute", inset: 0, background: `rgba(0,0,0,${Math.min(1,running*1.65)})`, flexDirection: "column", gap: 27}}>
    <div style={{display: "flex", font: "124px/1.1 Consolas, monospace", overflow: "hidden",
      transform: `translate(${-180*(1-running)}px,${-8*(1-running)}px) scale(${(76+48*running)/124})`,
      color: interpolateColors(running,[0,1],[ocean.mint,"#ffffff"])}}>
      {clock(seconds).split("").map((digit,i) => {
        const old = clock(seconds-1)[i];
        const shift = digit === old ? 0 : 100*(1-roll);
        return <span key={i} style={{position:"relative",transform:`translateY(${shift}%)`}}>
          {digit}{shift>0 && <span style={{position:"absolute",left:0,top:"-100%"}}>{old}</span>}
        </span>;
      })}
    </div>
    <div style={{...button, border: "1px solid #889399", width: 100, fontSize: 21, opacity: running*running, transform:`translateY(${18*(1-running)}px)`}}>Pause</div>
  </div>;
}
