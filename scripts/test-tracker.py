"""Generate a standalone test tracker from the same table reviewers see in Git."""
from pathlib import Path
from html import escape

rows = []
for line in Path("docs/android/beta-tests.md").read_text().splitlines():
    if line.startswith("| ") and line[2:5].isalnum() and line[3:5].isdigit():
        code, action, expected = map(str.strip, line.strip("|").split("|"))
        rows.append(f"""<tr id="{code}"><th>{code}</th><td>{escape(action)}</td><td>{escape(expected)}</td>
        <td><select aria-label="{code} result"><option>Pending</option><option>Pass</option><option>Fail</option>
        <option>Blocked</option></select></td><td><input aria-label="{code} notes"></td></tr>""")

page = """<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Tarane beta checks</title>
<style>body{background:#0b0a1a;color:#f7efe8;font:16px/1.5 system-ui;margin:3vw}
h1,th{color:#ffb347}td,th{padding:.65rem;border-bottom:1px solid #514357;text-align:left}
input,button,select{font:inherit;padding:.4rem;border-radius:.4rem}div{overflow:auto}</style>
<h1>Tarane beta checks</h1><label>Build / device / date <input id="build"></label>
<button id="save">Export CSV</button> <output id="count"></output>
<div><table><thead><tr><th>ID</th><th>Action</th><th>Expected</th><th>Result</th><th>Notes</th></tr></thead>
<tbody>""" + "".join(rows) + r"""</tbody></table></div>
<script>
const build = document.querySelector('#build'), rows = [...document.querySelectorAll('tbody tr')];
const fields = [build,...document.querySelectorAll('tbody input,tbody select')];
const values = () => fields.map(f => f.value);
try { JSON.parse(localStorage.taraneTests || '[]').forEach((v,i)=>fields[i].value=v); } catch {}
function refresh() {
  document.querySelector('#count').textContent = `${rows.filter(r=>r.querySelector('select').value==='Pass').length} / ${rows.length} passed`;
  try { localStorage.taraneTests = JSON.stringify(values()); } catch {}
}
document.addEventListener('input', refresh); refresh();
document.querySelector('#save').onclick = () => {
  const quote = s => '"' + s.replace(/^(\s*[=+@-])/, "'$1").replaceAll('"','""') + '"';
  const data = rows.map(r=>[build.value,r.id,r.cells[1].textContent,r.cells[2].textContent,
    r.querySelector('select').value,r.querySelector('input').value].map(quote).join(','));
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob(['Build,ID,Action,Expected,Result,Notes\r\n'+data.join('\r\n')],{type:'text/csv'}));
  a.download='tarane-tests.csv'; a.click(); setTimeout(()=>URL.revokeObjectURL(a.href),1000);
};
</script></html>"""
Path("dist").mkdir(exist_ok=True)
Path("dist/tarane-tests.html").write_text(page)
print(f"{len(rows)} checks")
