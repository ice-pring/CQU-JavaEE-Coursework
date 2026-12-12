import {
  argbFromHex,
  hexFromArgb,
  themeFromSourceColor,
  Hct,
  SchemeTonalSpot,
} from "@material/material-color-utilities";
import { readFile, writeFile, readdir } from "node:fs/promises";
import path from "node:path";
const root = path.resolve(import.meta.dirname, "..");
const theme = themeFromSourceColor(argbFromHex("#087F73"));
const custom = {
  light: {
    "success-container": "#dcefe3",
    "on-success-container": "#2f6449",
    "warning-container": "#f8efd9",
    "on-warning-container": "#715625",
    "warning-emphasis": "#876027",
    rating: "#85601b",
    "rating-outline": "#b2842e",
    "mint-container": "#ceeadd",
    "on-mint-container": "#315e4c",
    "peach-container": "#fae0d3",
    "on-peach-container": "#82503d",
    "blue-container": "#dce8f3",
    "on-blue-container": "#3a5c78",
    "lavender-container": "#e8e0f5",
    "on-lavender-container": "#6a528c",
    "photo-badge": "#fffffff0",
    "on-photo-badge": "#33463e",
  },
  dark: {
    "success-container": "#203d30",
    "on-success-container": "#a4d6b7",
    "warning-container": "#41351f",
    "on-warning-container": "#ebcf98",
    "warning-emphasis": "#e5c17f",
    rating: "#ebc570",
    "rating-outline": "#d7b467",
    "mint-container": "#254d3b",
    "on-mint-container": "#b3dfc6",
    "peach-container": "#593e31",
    "on-peach-container": "#f4cebb",
    "blue-container": "#304858",
    "on-blue-container": "#b9d5ed",
    "lavender-container": "#483955",
    "on-lavender-container": "#dcc5ef",
    "photo-badge": "#17231ff2",
    "on-photo-badge": "#e1eae4",
  },
};
const blocks = [];
let tokenCount = 0;
for (const mode of ["light", "dark"]) {
  const dark = mode === "dark";
  const scheme = new SchemeTonalSpot(
    Hct.fromInt(argbFromHex("#087F73")),
    dark,
    0,
  );
  const tokens = { ...theme.schemes[mode].toJSON() };
  for (const key of Object.keys(tokens))
    if (typeof scheme[key] === "number") tokens[key] = scheme[key];
  const tones = dark ? [6, 4, 10, 12, 17, 22] : [98, 100, 96, 94, 92, 90];
  for (const [index, name] of [
    "surface",
    "surfaceContainerLowest",
    "surfaceContainerLow",
    "surfaceContainer",
    "surfaceContainerHigh",
    "surfaceContainerHighest",
  ].entries())
    tokens[name] = scheme.neutralPalette.tone(tones[index]);
  const lines = Object.entries(tokens).map(
    ([key, value]) =>
      `  --md-sys-color-${key.replace(/[A-Z]/g, (x) => "-" + x.toLowerCase())}: ${hexFromArgb(value)};`,
  );
  lines.push(
    ...Object.entries(custom[mode]).map(
      ([key, value]) => `  --app-color-${key}: ${value};`,
    ),
  );
  blocks.push(
    `${dark ? ':root[data-theme="dark"]' : ":root"} {\n  color-scheme: ${mode};\n${lines.join("\n")}\n}`,
  );
  tokenCount += lines.length;
}
await writeFile(
  path.join(root, "src/main/webapp/assets/tokens.css"),
  "/* 使用Google Material Color Utilities生成，种子色#087F73；补充语义状态与头像配色。 */\n" +
    blocks.join("\n\n") +
    "\n",
);
const iconDir = path.join(root, "src/main/webapp/assets/icons");
let symbols = [];
for (const name of (await readdir(iconDir)).filter(
  (x) => x.endsWith(".svg") && x !== "symbols.svg",
)) {
  const source = await readFile(path.join(iconDir, name), "utf8");
  const viewBox = source.match(/\bviewBox="([^"]+)"/)?.[1] ?? "0 0 24 24";
  symbols.push(
    `<symbol id="${name.slice(0, -4)}" viewBox="${viewBox}">${source.replace(/^.*?<svg[^>]*>/s, "").replace(/<\/svg>\s*$/, "")}</symbol>`,
  );
}
await writeFile(
  path.join(iconDir, "symbols.svg"),
  `<svg xmlns="http://www.w3.org/2000/svg">${symbols.join("")}</svg>`,
);
console.log(
  `Generated ${tokenCount} light/dark color tokens and ${symbols.length} local symbols.`,
);
