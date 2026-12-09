// Summary page: the value of the latest scanned storage, most valuable item first,
// with each item's market situation (sold out / max price / stuck at the minimum).
// Needs main.js loaded first (uses $, esc, load, REMOTE).
//
// The data looks like this (from Server.java's priceScan):
//   {"screenshot": "test_warehouse-20261204-164346-2a0cf.png", "pricedAt": 1765312345678,
//    "rows": [{"Item": "Noc Ingot", "Quantity": 178200, "PriceEach": 103000, "Value": 18354600000,
//              "SellNow": 103000, "State": "NORMAL", "Message": ""}, ...]}

/** 1234567 -> "1,234,567";  null -> "—" (not sold on the market) */
const silver = n => n == null ? "—" : Number(n).toLocaleString("en-US");

/** How each market state looks: short tag text and its color class (see summary.css). */
const STATE_TAGS = {
    SOLD_OUT:   ["Sold out", "good"],
    AT_MAX:     ["Max price", "gold"],
    MIN_LISTED: ["Min-listed", "bad"],
};

/** "test_warehouse-20261204-164346-2a0cf.png" -> { name: "test_warehouse.png", when: "Dec 4, 2026, 4:43 PM" }
 *  (the server adds the upload date, time and a random code to every name; this turns it back) */
function screenshotInfo(file) {
    const m = /^(.*)-(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})-[0-9a-f]+(\.\w+)$/.exec(file || "");
    if (!m) return { name: file || "unknown screenshot", when: "" };
    const [, base, y, mo, d, h, mi, s, ext] = m;
    const date = new Date(+y, mo - 1, +d, +h, +mi, +s);
    return { name: base + ext, when: date.toLocaleString("en-US", { dateStyle: "medium", timeStyle: "short" }) };
}

/** The tag after an item's name; its full message shows when you hover over it. */
function stateTag(row) {
    const tag = STATE_TAGS[row.State];
    return tag ? ` <span class="tag ${tag[1]}" title="${esc(row.Message)}">${tag[0]}</span>` : "";
}

function renderValue(box, data) {
    const rows = (data && data.rows) || [];
    if (!rows.length) {
        box.innerHTML = '<p class="empty">No scan yet. Upload a screenshot on the home page.</p>';
        return;
    }

    // most valuable first; items with no market price go to the bottom
    rows.sort((a, b) => (b.Value ?? -1) - (a.Value ?? -1));

    const total = rows.reduce((sum, r) => sum + (r.Value || 0), 0);
    const sellNowTotal = rows.reduce((sum, r) => sum + (r.SellNow == null ? 0 : r.SellNow * r.Quantity), 0);
    const count = state => rows.filter(r => r.State === state).length;
    const unpriced = rows.filter(r => r.Value == null).length;
    const shot = screenshotInfo(data.screenshot);
    const pricedAt = data.pricedAt
        ? new Date(data.pricedAt).toLocaleString("en-US", { dateStyle: "medium", timeStyle: "short" }) : "";

    box.innerHTML = `
        <div class="value-total">
            <span class="label">Total storage value</span>
            <span class="amount">${silver(total)} <small>silver</small></span>
            <span class="sub">Selling everything now: about ${silver(sellNowTotal)} silver</span>
        </div>

        <div class="summary-head">
            <span>
                From <b>${esc(shot.name)}</b>${shot.when ? ` · scanned ${esc(shot.when)}` : ""}
                ${pricedAt ? ` · prices from ${esc(pricedAt)}` : ""}
                · ${rows.length} items${unpriced ? ` (${unpriced} not on the market)` : ""}
            </span>
            <input id="summary-search" type="search" placeholder="Search items...">
        </div>

        <div class="state-counts">
            <span class="tag good" title="Nobody is selling these: yours would sell instantly">${count("SOLD_OUT")} sold out</span>
            <span class="tag gold" title="In demand: selling at the highest price the game allows">${count("AT_MAX")} at max price</span>
            <span class="tag bad" title="Stuck at the lowest price the game allows, with many listed: hard to sell">${count("MIN_LISTED")} min-listed</span>
        </div>

        <div class="table-wrap">
            <table class="summary-table">
                <thead><tr>
                    <th class="rank">#</th>
                    <th>Item</th>
                    <th class="num">Quantity</th>
                    <th class="num">Price each</th>
                    <th class="num">Sell now</th>
                    <th class="num">Value</th>
                </tr></thead>
                <tbody>${rows.map((r, i) => `
                    <tr class="${r.Value == null ? "unpriced" : ""}">
                        <td class="rank">${i + 1}</td>
                        <td>${esc(r.Item)}${stateTag(r)}</td>
                        <td class="num">${silver(r.Quantity)}</td>
                        <td class="num">${silver(r.PriceEach)}</td>
                        <td class="num">${silver(r.SellNow)}</td>
                        <td class="num value">${silver(r.Value)}</td>
                    </tr>`).join("")}
                </tbody>
            </table>
        </div>`;

    // typing in the search box hides the rows whose item name doesn't match
    $("summary-search").oninput = e => {
        const q = e.target.value.toLowerCase();
        box.querySelectorAll("tbody tr").forEach(tr =>
            tr.hidden = !tr.cells[1].textContent.toLowerCase().includes(q));
    };
}

// Fill the page: on the website (through the PC's ngrok address), this browser's own last upload;
// on this computer (start.bat), the newest scan, priced by Server.java's /api/value.
if ($("summary-container")) {
    if (REMOTE) {
        let data = null;
        try { data = JSON.parse(localStorage.getItem("lastValue") || "null"); } catch (e) { /* nothing kept */ }
        renderValue($("summary-container"), data);
    } else {
        load("/value", "summary-container", renderValue);
    }
}
