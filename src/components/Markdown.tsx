import type { ReactNode } from "react";

/** Небольшой рендер Markdown: заголовки, списки, таблицы, блоки кода, **жирный** и `код`. */
function inline(text: string): ReactNode[] {
  return text.split(/(`[^`]+`|\*\*[^*]+\*\*)/g).map((part, i) => {
    if (part.startsWith("`"))
      return (
        <code key={i} className="rounded bg-white/10 px-1.5 py-0.5 font-mono text-[0.85em] break-all text-emerald-200">
          {part.slice(1, -1)}
        </code>
      );
    if (part.startsWith("**"))
      return (
        <strong key={i} className="font-semibold text-white">
          {part.slice(2, -2)}
        </strong>
      );
    return part;
  });
}

export function Markdown({ source }: { source: string }) {
  const lines = source.split("\n");
  const out: ReactNode[] = [];
  let i = 0;
  const isList = (l: string) => /^(-|\d+\.) /.test(l);

  while (i < lines.length) {
    const line = lines[i];
    const key = i;
    if (line.startsWith("```")) {
      const code: string[] = [];
      for (i++; i < lines.length && !lines[i].startsWith("```"); i++) code.push(lines[i]);
      i++;
      out.push(
        <pre key={key} className="overflow-x-auto rounded-lg bg-black/50 p-4 font-mono text-sm text-slate-200">
          {code.join("\n")}
        </pre>,
      );
    } else if (line.startsWith("#")) {
      const level = line.indexOf(" ");
      const cls = level === 1 ? "text-2xl" : level === 2 ? "mt-8 text-xl" : "mt-4 text-base";
      out.push(
        <h3 key={key} className={`${cls} font-semibold text-white`}>
          {inline(line.slice(level + 1))}
        </h3>,
      );
      i++;
    } else if (line.startsWith("|")) {
      const rows: string[][] = [];
      for (; i < lines.length && lines[i].startsWith("|"); i++) {
        if (!/^\|[\s|:-]+\|$/.test(lines[i])) rows.push(lines[i].slice(1, -1).split("|"));
      }
      out.push(
        <div key={key} className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <tbody>
              {rows.map((r, n) => (
                <tr key={n} className={`border-b border-white/10 ${n === 0 ? "font-semibold text-white" : ""}`}>
                  {r.map((c, m) => (
                    <td key={m} className="py-2 pr-4 align-top">
                      {inline(c.trim())}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>,
      );
    } else if (isList(line)) {
      const ordered = /^\d/.test(line);
      const items: string[] = [];
      for (; i < lines.length && isList(lines[i]); i++) items.push(lines[i].replace(/^(-|\d+\.) /, ""));
      const List = ordered ? "ol" : "ul";
      out.push(
        <List key={key} className={`space-y-1.5 pl-6 ${ordered ? "list-decimal" : "list-disc"}`}>
          {items.map((t, n) => (
            <li key={n}>{inline(t)}</li>
          ))}
        </List>,
      );
    } else {
      if (line.trim()) out.push(<p key={key}>{inline(line)}</p>);
      i++;
    }
  }
  return <div className="space-y-3 leading-relaxed text-slate-300">{out}</div>;
}
