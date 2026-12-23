import React from "react";
import { AbsoluteFill, Img, interpolate, staticFile, useCurrentFrame } from "remotion";
import { Backdrop } from "./components/remocn/backdrop";

const c = { canvas: "#0C1B25", surface: "#183441", text: "#F4FCFF", muted: "#C4DBE0", action: "#36EDD6", social: "#1DE8CF", work: "#54A9FF", video: "#FF9F91" };
const daily = [0, 0, 0, 0, 0, 0, 2, 7, 12, 14, 9, 6, 18, 10, 16, 12, 8, 7, 3, 2, 1, 0, 0, 0];
const weekly = [104, 118, 95, 142, 132, 155, 127];
const clamp = { extrapolateLeft: "clamp", extrapolateRight: "clamp" } as const;

const Chart: React.FC<{ week: boolean; selected: boolean }> = ({ week, selected }) => {
  const values = week ? weekly : daily;
  const max = week ? 180 : 24;
  return (
    <div>
      <div style={{ display: "flex", height: 150, alignItems: "end", gap: week ? 12 : 3, borderBottom: "1px solid #46606A", padding: "0 3px" }}>
        {values.map((value, i) => (
          <div key={i} style={{ position: "relative", flex: 1, height: `${(value / max) * 100}%`, minHeight: value ? 2 : 0, background: selected && i === 12 && !week ? c.action : c.work, borderRadius: "3px 3px 0 0", opacity: selected && i !== 12 && !week ? 0.45 : 0.9 }} />
        ))}
      </div>
      <div style={{ display: "flex", justifyContent: "space-between", marginTop: 8, color: c.muted, fontSize: 13 }}>
        {(week ? ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"] : ["12 AM", "6 AM", "12 PM", "6 PM", "11 PM"]).map(label => <span key={label}>{label}</span>)}
      </div>
      <div style={{ height: 22, marginTop: 10, fontSize: 15, color: c.muted }}>{selected && !week ? "12 PM – 1 PM · 18m" : "\u00a0"}</div>
    </div>
  );
};

const Phone: React.FC<{ frame: number }> = ({ frame }) => {
  const week = frame >= 600;
  const selected = frame >= 360 && !week;
  const entrance = interpolate(frame, [0, 70], [45, 0], clamp);
  return (
    <div style={{ position: "absolute", top: 75, right: 285, width: 405, height: 905, borderRadius: 46, padding: 9, background: "#31515B", transform: `translateY(${entrance}px)`, boxShadow: "0 20px 60px rgba(0,0,0,.25)" }}>
      <div style={{ height: "100%", borderRadius: 38, overflow: "hidden", background: c.canvas, color: c.text, padding: "22px 24px 20px", boxSizing: "border-box" }}>
        <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13, color: c.muted }}><span>9:41</span><span>● ▰</span></div>
        <div style={{ marginTop: 24, fontSize: 27, fontWeight: 600 }}>Home</div>
        <div style={{ display: "flex", padding: 4, marginTop: 18, borderRadius: 16, background: c.surface, fontSize: 16 }}>
          {["Daily", "Weekly"].map((label, i) => <div key={label} style={{ flex: 1, textAlign: "center", padding: "10px 0", borderRadius: 12, background: Number(week) === i ? "#34545E" : "transparent", color: Number(week) === i ? c.text : c.muted }}>{label}</div>)}
        </div>
        <div style={{ margin: "21px 0", display: "flex", justifyContent: "space-between", color: c.muted, fontSize: 14 }}><span>‹</span><span>{week ? "Sun, 9 Jun – Sat, 15 Jun 2024" : "Sat, 15 Jun 2024"}</span><span>›</span></div>
        <div style={{ fontSize: 50, lineHeight: 1.1, fontWeight: 500, fontVariantNumeric: "tabular-nums" }}>{week ? "14h 33m" : "2h 7m"}</div>
        <div style={{ color: c.muted, fontSize: 13, margin: "8px 0 22px" }}>{week ? "168 unlocks   ·   412 opens   ·   0 blocks" : "24 unlocks   ·   59 opens   ·   0 blocks"}</div>
        <Chart week={week} selected={selected} />
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginTop: 23 }}><span style={{ fontSize: 22, fontWeight: 500 }}>Most used</span><span style={{ color: c.muted, fontSize: 14 }}>Search apps</span></div>
        {[
          { name: "Social", daily: "55m", weekly: "5h 48m", color: c.social, percent: 44 },
          { name: "Work", daily: "42m", weekly: "4h 50m", color: c.work, percent: 33 },
          { name: "Video", daily: "30m", weekly: "3h 55m", color: c.video, percent: 23 },
        ].map(item => <div key={item.name} style={{ padding: "17px 0", borderBottom: "1px solid #29434D" }}>
          <div style={{ display: "flex", justifyContent: "space-between", fontSize: 17 }}><span>{item.name}</span><span>{week ? item.weekly : item.daily}</span></div>
          <div style={{ height: 5, background: "#29434D", borderRadius: 8, marginTop: 11 }}><div style={{ height: "100%", width: `${item.percent}%`, background: item.color, borderRadius: 8 }} /></div>
        </div>)}
        <div style={{ display: "flex", justifyContent: "space-between", marginTop: 23, fontSize: 13, color: c.muted }}><span style={{ color: c.action }}>Home</span><span>Reports</span><span>Budgets</span><span>Focus</span></div>
        {((frame >= 342 && frame < 380) || (frame >= 582 && frame < 620)) && <div style={{ position: "absolute", left: frame < 500 ? 196 : 275, top: frame < 500 ? 450 : 134, width: 34, height: 34, borderRadius: "50%", border: `3px solid ${c.action}`, background: "rgba(54,237,214,.18)", opacity: interpolate(frame % 240, [102, 120, 140], [0, 1, 0], clamp), pointerEvents: "none" }} />}
      </div>
    </div>
  );
};

export const ScaevoInsights: React.FC = () => {
  const frame = useCurrentFrame();
  const intro = interpolate(frame, [0, 35], [0, 1], clamp);
  const close = interpolate(frame, [945, 970], [1, 0], clamp);
  const wordmark = interpolate(frame, [960, 985], [0, 1], clamp);
  const caption = frame < 360 ? "Understand your\nscreen time." : frame < 600 ? "See when your\ntime adds up." : "See your time\nmore clearly.";
  return (
    <Backdrop fill={{ type: "color", value: c.canvas }} padding={0} radius={0} shadow="">
      <AbsoluteFill style={{ fontFamily: '"Segoe UI", sans-serif', color: c.text }}>
        <div style={{ opacity: close }}>
          <div style={{ position: "absolute", left: 180, top: 330, opacity: intro, maxWidth: 640 }}>
            <div style={{ fontSize: 26, color: c.action, marginBottom: 28 }}>Scaevo</div>
            <div style={{ whiteSpace: "pre-line", fontSize: 72, lineHeight: 1.15, fontWeight: 500, letterSpacing: -2 }}>{caption}</div>
            <div style={{ width: 72, height: 3, background: c.action, marginTop: 36 }} />
          </div>
          <Phone frame={frame} />
        </div>
        <AbsoluteFill style={{ opacity: wordmark, justifyContent: "center", alignItems: "center", background: c.canvas }}>
          <div style={{ display: "flex", alignItems: "center", fontSize: 96, fontWeight: 500, letterSpacing: -4 }}>
            <Img src={staticFile("scaevo-mark.svg")} style={{ width: 140, height: 140, marginRight: -30 }} />
            <span>caevo</span>
          </div>
        </AbsoluteFill>
      </AbsoluteFill>
    </Backdrop>
  );
};
