import { AbsoluteFill, Img, staticFile, useCurrentFrame } from "remotion";
import { Activity, center, home, inspectZoom, ocean, progress, smooth, Tabs } from "./Activity";
import { Budgets, edit, Focus, Overlay, timer } from "./Controls";
import { Backdrop } from "./components/remocn/backdrop";

const launch = 49;
const budgets = 457;
const focus = 763;
const logo = staticFile("scaevo-mark.svg");

function Tide({frame, camera}: {frame: number; camera: number}) {
  // Periodic phase keeps the moving contours continuous across the last/first frame.
  const phase = Math.sin(2*Math.PI*frame/1200);
  return <svg width={1920} height={1080} style={{position:"absolute", opacity: 1-camera}}>
    <defs>
      <linearGradient id="crest" x1="0" x2="1" y1="0" y2=".28">
        <stop stopColor="#1E4764"/><stop offset=".56" stopColor="#158C94"/><stop offset="1" stopColor="#76EDDC"/>
      </linearGradient>
    </defs>
    <g fill="none" stroke="url(#crest)" strokeWidth="1.5">
      {Array.from({length: 36},(_,i) => {
        const y = 812+i*8;
        const curl = 105*phase + 13*i;
        return <path key={i} opacity={.12+.24*(1-i/36)}
          d={`M-50 ${y} C510 ${y+180} 792 ${1070-curl} 1130 ${600+i*12} S1680 ${-80+curl} 1990 ${272+i*15}`}/>;
      })}
    </g>
  </svg>;
}

function Touch({age}: {age: number}) {
  if (age < -18 || age > 21) return null;
  const down = progress(age,-18,18);
  const release = smooth(age,0,21);
  return <div style={{...center, position: "absolute", width: 56, height: 56, transform: "translate(-50%, -50%)",
    opacity: down*(1-release), pointerEvents: "none"}}>
    <div style={{position: "absolute", inset: 0, border: "1.5px solid white", borderRadius: "50%",
      boxShadow: "0 0 0 1px #06263D55", background: "#B9FFF530", transform: `scale(${1-.39*smooth(age,-9,9)+.85*release})`}}/>
    <div style={{width: 16, height: 16, borderRadius: "50%", background: "white", boxShadow: "0 1px 6px #00223888",
      transform: `scale(${1.2-.4*down})`}}/>
  </div>;
}

// All tap positions are in the same 960 × 540 space as the controls, before the camera transform.
const actions = [
  [home.previous,48,110], [home.next,548,110], [home.week,848,48], [home.inspect,218,376],
  [budgets,591,496], [edit.open,836,220], [edit.select,304,212],
  [edit.four,626,227], [edit.five,720,227], [edit.save,488,450],
  [focus,813,496], [timer.resume,177,373], [timer.pause,480,352], [timer.relax,421,373],
];

function DemoTouches({frame: f}: {frame: number}) {
  return <>{actions.map(([at,x,y],i) => {
    const age = f-at;
    if (age < -21 || age > 21) return null;
    const approach = 1-smooth(age,-21,16);
    const horizontal = Math.sign((actions[i-1]?.[1] ?? 480)-x);
    return <div key={at} style={{position:"absolute",left:x,top:y,
      transform:`translate(${horizontal*approach*32}px, ${approach*20}px)`}}><Touch age={age}/></div>;
  })}</>;
}

function App({frame: f}: {frame: number}) {
  const toBudgets = smooth(f,budgets,28);
  const toFocus = smooth(f,focus,28);
  const zoom = inspectZoom(f);
  const screens = [
    {Screen: Activity, offset: -toBudgets, opacity: 1-toBudgets},
    {Screen: Budgets, offset: 1-toBudgets-toFocus, opacity: toBudgets-toFocus},
    {Screen: Focus, offset: 1-toFocus, opacity: toFocus},
  ];
  return <AbsoluteFill style={{background: ocean.bg, fontVariantNumeric: "tabular-nums",
    transformOrigin: "left top", transform: `translate(${20*zoom}px,${-129*zoom}px) scale(${1+.48*zoom})`}}>
    {screens.map(({Screen,offset,opacity},i) => opacity > 0 && <div key={i} style={{
      position: "absolute", inset: "0 0 80px", padding: "18px 32px 0", background: ocean.bg,
      transform: `translateX(${offset*(offset < 0 ? 160 : 960)}px)`,
      boxShadow: offset > 0 ? "-8px 0 28px #01101955" : "none"}}>
      <div style={{opacity: offset < 0 ? opacity : 1, transform: `scale(${1-.04*Math.abs(offset)})`}}>
        <Screen frame={f}/>
      </div>
    </div>)}
    <div style={{position: "absolute", bottom: 19, left: 32, right: 32, opacity: 1-zoom}}>
      <Tabs labels={["Home","Reports","Budgets","Focus"]} position={2*toBudgets+toFocus}/>
    </div>
    <Overlay frame={f}/>
    <DemoTouches frame={f}/>
    <div style={{position: "absolute", left: 428, bottom: 5, width: 104, height: 3, borderRadius: 4, background: "#DFEEF3A8"}}/>
  </AbsoluteFill>;
}

function Launcher({frame: f}: {frame: number}) {
  const press = progress(f,launch-9,9)-progress(f,launch,9);
  return <AbsoluteFill style={{background: "#0E3343", overflow: "hidden"}}>
    <svg width="100%" height="100%" viewBox="0 0 408 864" preserveAspectRatio="xMidYMid slice" style={{position: "absolute"}}>
      <defs>
        <linearGradient id="sea" x2=".85" y2="1">
          <stop stopColor="#36EDD6"/><stop offset=".52" stopColor="#116A89"/><stop offset="1" stopColor="#082436"/>
        </linearGradient>
      </defs>
      <path d="M-30 225 Q240 280 245 440 T490 680 V900 H-30Z" fill="#19566D"/>
      <path d="M455 191 C174 268 340 559 -36 541 V880 H455Z" fill="url(#sea)"/>
      <path d="M-26 364 C164 388 82 754 455 635 V880 H-26Z" fill="#0D3E50"/>
      <path d="M-20 679 C151 650 211 381 441 428 V880 H-20Z" fill="url(#sea)"/>
      <path d="M-20 721 C123 691 283 476 443 537 V880 H-20Z" fill="#0D354B"/>
      <path d="M-20 756 Q166 769 433 578 V890 H-20Z" fill="#092332"/>
    </svg>
    <div style={{position: "absolute", top: 20, left: "50%", transform: "translateX(-50%)", width: 17, height: 17, borderRadius: 20, background: "#050F16"}}/>
    <div style={{position: "absolute", top: "12%", width: "100%", textAlign: "center", fontSize: 21}}>
      <div style={{fontSize: 85, fontWeight: 350, lineHeight: 1.22}}>21:41</div>Saturday, 15 June
    </div>
    <div style={{position: "absolute", left: "50%", top: "69%", transform: "translate(-50%,-50%)"}}>
      <div style={{...center, background: ocean.ink, width: 92, height: 92, borderRadius: 28, transform: `scale(${1-.12*press})`}}>
        <Img src={logo} width={100} height={100}/>
      </div>
      <div style={{position: "absolute", width: "100%", textAlign: "center", top: 100, fontSize: 20}}>Scaevo</div>
    </div>
    <div style={{position: "absolute", left: "50%", top: "69%", transform: "scale(1.7)"}}><Touch age={f-launch}/></div>
    <div style={{position: "absolute", left: "35%", bottom: 15, width: "30%", height: 5, background: ocean.quiet, borderRadius: 6}}/>
  </AbsoluteFill>;
}

export function ScaevoLoop() {
  const f = useCurrentFrame();
  const camera = smooth(f,launch,54) - smooth(f,1100,76);
  const app = smooth(f,launch+2,31) - smooth(f,1121,42);
  const reveal = smooth(f,launch+8,25) - smooth(f,1120,35);
  const width = 408 + 1512*camera;
  const height = 864 + 216*camera;
  const radius = 49*(1-camera);
  const rim = 11*(1-camera);
  const appScale = .48 + 1.52*camera;
  const wordmark = 1-smooth(f,launch,31)+smooth(f,1125,42);
  return <Backdrop fill={{type: "color", value: ocean.bg}} padding={0} radius={0} shadow="">
    <AbsoluteFill style={{color: ocean.ink, fontFamily: '"Segoe UI Variable","Segoe UI",sans-serif'}}>
      {camera<1 && <Tide frame={f} camera={camera}/>}
      <div style={{position: "absolute", left: 212, top: 379, opacity: wordmark}}>
        <div style={{display: "flex", alignItems: "center", fontSize: 172, lineHeight: 1, fontWeight: 600, fontStyle: "italic", letterSpacing: -7}}>
          <div style={{width: 222, height: 222, margin: "0 -71px 0 -74px", background: ocean.mint,
            mask: `url("${logo}") center / contain no-repeat`}}/>caevo
        </div>
        <div style={{fontSize: 48, color: ocean.quiet, marginTop: 10, transform: `translateY(${(1-wordmark)*24}px)`, opacity: wordmark}}>Where did your time go?</div>
      </div>
      <div style={{position: "absolute", left: 1406-446*camera, top: 540, width, height, transform: "translate(-50%, -50%)",
        borderRadius: radius, boxShadow: `0 0 0 ${rim*.72}px #061218, 0 0 0 ${rim}px #60818C, 0 36px 90px #0007`, overflow: "hidden"}}>
        {app < 1 && <Launcher frame={f}/>}
        {app > 0 && <AbsoluteFill style={{...center, background: ocean.bg, overflow: "hidden",
          borderRadius: 32*(1-app), opacity: Math.min(1,app*5),
          transformOrigin: "50% 69%", transform: `scale(${app+(1-app)*92/width},${app+(1-app)*92/height})`}}>
          <div style={{position: "relative", width: 960, height: 540, flexShrink: 0, opacity: reveal,
            transform: `scale(${appScale})`}}>
            <App frame={f}/>
          </div>
        </AbsoluteFill>}
      </div>
    </AbsoluteFill>
  </Backdrop>;
}
