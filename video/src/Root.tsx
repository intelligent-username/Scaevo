import { Composition } from "remotion";
import { ScaevoInsights } from "./ScaevoInsights";
import { ScaevoLoop } from "./ScaevoLoop";

export const RemotionRoot: React.FC = () => {
  return (
    <>
      <Composition id="ScaevoLoop" component={ScaevoLoop} durationInFrames={1200} fps={60} width={1920} height={1080} />
      <Composition id="ScaevoInsights" component={ScaevoInsights} durationInFrames={1080} fps={60} width={1920} height={1080} />
    </>
  );
};
