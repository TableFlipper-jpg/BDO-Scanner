// Where the scanner (Server.java) is:
//  - pages on Render: the PC running start-backend.bat, reached through its ngrok address:
//    (the ngrok address from start-backend.bat, with https:// and no slash at the end).
//  - pages from Server.java itself (http://localhost:5000): the same site.
//  - opened as a plain file: Server.java on this computer.
const PC_BACKEND = "https://overlying-levitator-tingle.ngrok-free.dev";

const LOCAL = location.protocol === "file:" || ["localhost", "127.0.0.1"].includes(location.hostname);
const ONLINE_SERVER = location.protocol === "file:" ? "http://localhost:5000"
    : (!LOCAL && PC_BACKEND) ? PC_BACKEND : location.origin;

const API = ONLINE_SERVER + "/api",
    $ = id => document.getElementById(id);

// ngrok's free plan shows a "you are about to visit" page instead of the answer unless this header is sent
const HEADERS = { "ngrok-skip-browser-warning": "1" };

const esc = v => String(v ?? "").replace(/[&<>"']/g, ch => `&#${ch.charCodeAt(0)};`);



function makeTable(box, rows) {
    if (!rows.length) return box.textContent = "No data yet. Upload a file first.";
    const cols = Object.keys(rows[0]);
    box.innerHTML = "<table><thead><tr>" + cols.map(c => `<th>${esc(c)}</th>`).join("") + "</tr></thead><tbody>" +
        rows.map(r => "<tr>" + cols.map(c => `<td>${esc(r[c])}</td>`).join("") + "</tr>").join("") + "</tbody></table>";
}


// Fills the element with id `id` from the address API + path; `draw` turns the answer into HTML
// (a plain table unless a page gives its own, like summary.js does).
function load(path, id, draw = makeTable) {
    const box = $(id);
    if (!box) return;
    return fetch(API + path, { headers: HEADERS }).then(r => r.ok ? r.json() : Promise.reject())
        .then(data => draw(box, data))
        .catch(() => box.textContent = "Could not reach the scanner. Is it running?");
}



function chooseFile(file) {
    const label = $("file-name");
    if (!file) return;
    const ok = ["image/png", "image/jpeg", "application/pdf"].includes(file.type);
    label.className = ok ? "" : "error";
    label.textContent = ok ? "Uploading " + file.name + "..." : "Please choose a PNG, JPG, or PDF file.";
    if (!ok) return;
    const form = new FormData();
    form.append("file", file);
    label.textContent = "Uploading and scanning " + file.name + "... (this can take a minute)";
    const result = $("scan-result");
    if (result) result.textContent = "";
    // the answer comes back once the scanner is done: {status:"ok", rows:[...]}, {status:"saved", message},
    // or, when the upload is refused (too big, too many, not a PNG...), {status:"error", message}
    return fetch(API + "/upload", { method: "POST", body: form, headers: HEADERS })
        .then(r => r.json().catch(() => ({})).then(answer => r.ok ? answer : Promise.reject(answer)))
        .then(answer => {
            label.textContent = answer.status === "ok" ? "Scanned: " + file.name : answer.message || "Uploaded: " + file.name;
            if (result && answer.rows) makeTable(result, answer.rows);
            if (answer.rows) remember(answer.rows);
            // the storage's market value, for the Summary page (summary.js reads it back)
            if (answer.value) {
                try { localStorage.setItem("lastValue", JSON.stringify(answer.value)); } catch (e) { /* private window */ }
            }
            if (!REMOTE) return load("/files", "uploads-container");
        })
        .catch(answer => {
            label.className = "error";
            label.textContent = answer && answer.message || "Upload failed. Is the scanner running? Please try again.";
        });
}

// Through the PC's public address the scanner only answers uploads (it does not show anyone's scans to everyone),
// so this browser keeps the results of its own last upload for the Summary page.
const REMOTE = PC_BACKEND && ONLINE_SERVER === PC_BACKEND;

function remember(rows) {
    try { localStorage.setItem("lastScan", JSON.stringify(rows)); } catch (e) { /* private window: not kept */ }
}

if ($("file-input")) $("file-input").onchange = e => { chooseFile(e.target.files[0]); e.target.value = ""; };
[["graph-btn", "graph.html"], ["summary-btn", "summary.html"]].forEach(([id, page]) => { if ($(id)) $(id).onclick = () => location.href = page; });
load("/graph", "graph-container");
if (!REMOTE) load("/files", "uploads-container");
// The Summary page fills itself: see summary.js
