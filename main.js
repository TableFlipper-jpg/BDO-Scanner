// Server.java serves these pages and the /api addresses from the same site, so online (Render) the API is
// wherever this page came from. Opened as a plain file, the page talks to Server.java on this computer.
const ONLINE_SERVER = location.protocol === "file:" ? "http://localhost:5000" : location.origin;

const API = (["localhost", "127.0.0.1"].includes(location.hostname) ? "http://localhost:5000" : ONLINE_SERVER) + "/api",
    $ = id => document.getElementById(id);

const esc = v => String(v ?? "").replace(/[&<>"']/g, ch => `&#${ch.charCodeAt(0)};`);



function makeTable(box, rows) {
    if (!rows.length) return box.textContent = "No data yet. Upload a file first.";
    const cols = Object.keys(rows[0]);
    box.innerHTML = "<table><thead><tr>" + cols.map(c => `<th>${esc(c)}</th>`).join("") + "</tr></thead><tbody>" +
        rows.map(r => "<tr>" + cols.map(c => `<td>${esc(r[c])}</td>`).join("") + "</tr>").join("") + "</tbody></table>";
}


function load(path, id) {
    const box = $(id);
    if (!box) return;
    return fetch(API + path).then(r => r.ok ? r.json() : Promise.reject())
        .then(rows => makeTable(box, rows))
        .catch(() => box.textContent = "Could not load data.");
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
    return fetch(API + "/upload", { method: "POST", body: form })
        .then(r => r.ok || Promise.reject())
        .then(() => { label.textContent = "Uploaded: " + file.name; return load("/files", "uploads-container"); })
        .catch(() => { label.className = "error"; label.textContent = "Upload failed. Please try again."; });
}

if ($("file-input")) $("file-input").onchange = e => { chooseFile(e.target.files[0]); e.target.value = ""; };
[["graph-btn", "graph.html"], ["summary-btn", "summary.html"]].forEach(([id, page]) => { if ($(id)) $(id).onclick = () => location.href = page; });
load("/files", "uploads-container"); load("/graph", "graph-container"); load("/summary", "summary-container");
