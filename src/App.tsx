import { useState } from "react";
import apkUrl from "../release/AdShield-1.0.0.apk?url&inline";
import zipUrl from "../release/AdShield-source.zip?url&inline";
import checksum from "../release/SHA256SUMS?raw";
import readme from "../android/README.md?raw";
import troubleshooting from "../android/TROUBLESHOOTING.md?raw";
import { Markdown } from "./components/Markdown";
import { cn } from "./utils/cn";

const raw = import.meta.glob(
  [
    "../android/*.{kts,properties,md}",
    "!../android/{local,keystore}.properties",
    "../android/gradle/wrapper/*.properties",
    "../android/app/*.{kts,pro}",
    "../android/app/src/**/*.{kt,xml,txt}",
  ],
  { query: "?raw", import: "default", eager: true },
) as Record<string, string>;

const files = Object.fromEntries(Object.entries(raw).map(([k, v]) => [k.replace("../android/", ""), v]));
const paths = Object.keys(files).sort();

type Node = { [name: string]: Node | null };
const tree: Node = {};
for (const path of paths) {
  const parts = path.split("/");
  let node = tree;
  parts.forEach((part, i) => {
    if (i === parts.length - 1) node[part] = null;
    else node = (node[part] ??= {}) as Node;
  });
}

function download(dataUrl: string, name: string, type: string) {
  const binary = atob(dataUrl.slice(dataUrl.indexOf(",") + 1));
  const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
  const url = URL.createObjectURL(new Blob([bytes], { type }));
  const a = document.createElement("a");
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

const sizeMb = (dataUrl: string) => (((dataUrl.length - dataUrl.indexOf(",") - 1) * 0.75) / 1048576).toFixed(1);

function Tree({
  node,
  prefix,
  selected,
  onSelect,
}: {
  node: Node;
  prefix: string;
  selected: string;
  onSelect: (p: string) => void;
}) {
  return (
    <ul className={prefix ? "ml-3 border-l border-white/10 pl-2" : ""}>
      {Object.entries(node)
        .sort(([a, x], [b, y]) => Number(x === null) - Number(y === null) || a.localeCompare(b))
        .map(([name, child]) => {
          // Цепочки папок из одного элемента (com/adshield/blocker) сворачиваются в одну строку.
          let label = name;
          let current = child;
          while (current && Object.keys(current).length === 1 && Object.values(current)[0] !== null) {
            const [next, value] = Object.entries(current)[0];
            label += "/" + next;
            current = value;
          }
          const path = prefix + label;
          return (
            <li key={name}>
              {current === null ? (
                <button
                  onClick={() => onSelect(path)}
                  className={cn(
                    "w-full rounded px-2 py-0.5 text-left hover:bg-white/10",
                    selected === path && "bg-emerald-500/20 text-emerald-200",
                  )}
                >
                  {label}
                </button>
              ) : (
                <>
                  <div className="px-2 py-0.5 text-slate-500">{label}/</div>
                  <Tree node={current} prefix={path + "/"} selected={selected} onSelect={onSelect} />
                </>
              )}
            </li>
          );
        })}
    </ul>
  );
}

function Code() {
  const [selected, setSelected] = useState("app/src/main/java/com/adshield/blocker/vpn/AdBlockVpnService.kt");
  const [copied, setCopied] = useState("");
  const content = files[selected] ?? "";

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(content);
      setCopied(selected);
    } catch {
      setCopied("");
    }
  };

  return (
    <div className="grid gap-4 lg:grid-cols-[20rem_minmax(0,1fr)]">
      <nav className="max-h-72 overflow-auto rounded-xl border border-white/10 bg-white/5 p-2 font-mono text-xs text-slate-300 lg:max-h-[75vh]">
        <Tree node={tree} prefix="" selected={selected} onSelect={setSelected} />
      </nav>
      <div className="min-w-0 overflow-hidden rounded-xl border border-white/10 bg-black/40">
        <div className="flex items-center justify-between gap-3 border-b border-white/10 px-4 py-2 text-xs">
          <span className="truncate font-mono text-slate-400">{selected}</span>
          <button onClick={copy} className="shrink-0 rounded bg-white/10 px-3 py-1 text-white hover:bg-white/20">
            {copied === selected ? "Скопировано" : "Копировать"}
          </button>
        </div>
        <pre className="max-h-[75vh] overflow-auto p-4 font-mono text-xs leading-5 text-slate-200">{content}</pre>
      </div>
    </div>
  );
}

const tabs = ["Описание", "Проблемы и решения", "Исходный код"] as const;

export default function App() {
  const [tab, setTab] = useState<(typeof tabs)[number]>("Описание");

  return (
    <div className="min-h-screen bg-slate-950 text-slate-300">
      <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6">
        <header>
          <p className="font-mono text-sm text-emerald-400">Android 8.0+ · без root · Kotlin + Compose</p>
          <h1 className="mt-2 text-4xl font-bold tracking-tight text-white sm:text-5xl">AdShield</h1>
          <p className="mt-3 max-w-2xl text-lg">
            Блокировщик рекламы на локальном VPN: запросы к рекламным доменам получают ответ 0.0.0.0, остальной трафик идёт
            напрямую.
          </p>
          <div className="mt-6 flex flex-wrap gap-3">
            <button
              onClick={() => download(apkUrl, "AdShield-1.0.0.apk", "application/vnd.android.package-archive")}
              className="rounded-xl bg-emerald-500 px-7 py-4 text-lg font-semibold text-slate-950 hover:bg-emerald-400"
            >
              ⬇ Скачать APK ({sizeMb(apkUrl)} МБ)
            </button>
            <button
              onClick={() => download(zipUrl, "AdShield-source.zip", "application/zip")}
              className="rounded-xl border border-white/20 px-6 py-4 font-medium text-white hover:bg-white/10"
            >
              Проект Android Studio (.zip)
            </button>
          </div>
          <p className="mt-3 font-mono text-xs break-all text-slate-500">SHA-256 APK: {checksum.split(/\s+/)[0]}</p>
        </header>

        <div className="mt-6 rounded-xl border border-amber-400/30 bg-amber-400/10 p-4 text-amber-100">
          <b>Чего приложение не может:</b> убрать всю рекламу в YouTube и в тех играх и приложениях, где она приходит с того же
          домена, что и контент. Фильтр по DNS видит только имя домена, но не содержимое соединения.
        </div>

        <div role="tablist" className="mt-10 flex gap-1 overflow-x-auto border-b border-white/10">
          {tabs.map((t) => (
            <button
              key={t}
              role="tab"
              aria-selected={tab === t}
              onClick={() => setTab(t)}
              className={cn(
                "border-b-2 px-4 py-3 text-sm font-medium whitespace-nowrap",
                tab === t ? "border-emerald-400 text-white" : "border-transparent text-slate-400 hover:text-white",
              )}
            >
              {t}
            </button>
          ))}
        </div>

        <main className="py-8">
          {tab === "Исходный код" ? (
            <Code />
          ) : (
            <div className="max-w-3xl">
              <Markdown source={tab === "Описание" ? readme : troubleshooting} />
            </div>
          )}
        </main>
      </div>
    </div>
  );
}
