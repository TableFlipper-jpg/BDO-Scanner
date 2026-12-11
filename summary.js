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

const AFTER_TAX = 0.845;   // what you keep of a sale with a Value Pack

/** Positive numbers get a plus sign. */
const signed = n => n == null ? "—" : (n > 0 ? "+" : "") + silver(n);

/** "1,000 Wheat, 50 Salt" */
const itemList = items => (items || []).map(i => `${silver(Math.round(i.Quantity))} ${esc(i.Item)}`).join(", ");

/** A table of crafts. */
function craftTable(crafts) {
    // the missing ingredient has no price, so its cost isn't included
    const before = c => c.Need && c.NoPrice.split(", ").includes(c.Need[0].Item)
        ? `<small class="craft-uses">before ${esc(c.Need[0].Item)}</small>` : "";
    return `
        <div class="table-wrap">
            <table class="summary-table">
                <thead><tr>
                    <th class="rank">#</th>
                    <th>Item</th>
                    <th class="num">Can make</th>
                    <th class="num">Crafted value</th>
                    <th class="num">Ingredients value</th>
                    <th class="num">Profit</th>
                </tr></thead>
                <tbody>${crafts.map((c, i) => `
                    <tr class="${c.Value == null ? "unpriced" : ""}">
                        <td class="rank">${i + 1}</td>
                        <td>${esc(c.Item)}${c.NoPrice
                            ? ` <span class="tag gold" title="No market or vendor price, counted as 0: ${esc(c.NoPrice)}">Missing prices</span>` : ""}
                            ${c.Need ? `<small class="craft-need">Needs ${itemList(c.Need)}</small>` : ""}
                            <small class="craft-uses">Uses ${itemList(c.Uses)}${c.Bonus.length
                                ? `<br>Bonus: ${itemList(c.Bonus)}` : ""}</small></td>
                        <td class="num">${silver(Math.round(c.CanMake))}</td>
                        <td class="num">${silver(c.Value)}</td>
                        <td class="num">${silver(c.IngredientsValue)}</td>
                        <td class="num ${c.Profit > 0 ? "gain" : c.Profit < 0 ? "loss" : ""}">${signed(c.Profit)}${before(c)}</td>
                    </tr>`).join("")}
                </tbody>
            </table>
        </div>`;
}

/** What is still in the storage after the plan. */
function leftoverTable(items) {
    return `
        <div class="table-wrap">
            <table class="summary-table">
                <thead><tr>
                    <th class="rank">#</th>
                    <th>Item</th>
                    <th class="num">Left over</th>
                    <th class="num">Value</th>
                </tr></thead>
                <tbody>${items.map((r, i) => `
                    <tr class="${r.Value == null ? "unpriced" : ""}">
                        <td class="rank">${i + 1}</td>
                        <td>${esc(r.Item)}</td>
                        <td class="num">${silver(r.Quantity)}</td>
                        <td class="num value">${silver(r.Value)}</td>
                    </tr>`).join("")}
                </tbody>
            </table>
        </div>`;
}

/** The "Can be crafted" view: the plan, missing one ingredient, the leftovers, then everything craftable. */
function craftedHtml(crafted) {
    if (!crafted || !crafted.plan) return '<p class="empty">Crafting results aren\'t available for this scan.</p>';
    const { plan, leftovers, all, missing } = crafted;
    const sum = (rows, key) => rows.reduce((total, r) => total + (r[key] || 0), 0);
    const losing = all.filter(c => c.Profit < 0);
    const others = all.filter(c => !(c.Profit < 0));   // includes items without a market price

    return `
        ${plan.length ? `
            <div class="value-total">
                <span class="label">Crafting plan profit</span>
                <span class="amount">${signed(sum(plan, "Profit"))} <small>silver</small></span>
                <span class="sub">Worth about ${silver(sum(plan, "Value") + sum(leftovers, "Value"))} silver after crafting,
                    leftovers included</span>
            </div>
            <p class="craft-note">Most profitable first, using up ingredients as it goes.
                Values are after market tax with a Value Pack. Ingredients the market doesn't sell count at their vendor price.</p>
            ${craftTable(plan)}`
        : '<p class="empty">Nothing in this storage is worth crafting right now.</p>'}

        ${missing.length ? `
            <details class="craft-more">
                <summary>Missing one ingredient (${missing.length})</summary>
                <p class="craft-note">You have everything else for these. The profit includes buying the missing ingredient,
                    if the market has enough. "Before" means its price isn't known, so that cost isn't included.</p>
                ${craftTable(missing)}
            </details>` : ""}

        ${plan.length ? `
            <h4 class="part-sub">Leftover items</h4>
            ${leftoverTable(leftovers)}` : ""}

        ${all.length ? `
            <h4 class="part-sub">Everything you could craft (${all.length})</h4>
            <p class="craft-note">Each row is if you only craft that item, so don't add the profits together.</p>
            <input id="craft-search" type="search" placeholder="Search items or ingredients..."
                aria-label="Search items or ingredients">
            <div id="craft-others">
                ${others.length ? craftTable(others) : '<p class="empty">Everything you could craft would lose silver right now.</p>'}
            </div>
            <p id="craft-none" class="empty" hidden>No profitable craft matches your search.</p>
            ${losing.length ? `
                <details class="craft-more" id="craft-losing">
                    <summary>Would lose silver (<span id="losing-count">${losing.length}</span>)</summary>
                    <p class="craft-note">The ingredients are worth more than the crafted item.</p>
                    ${craftTable(losing)}
                </details>` : ""}` : ""}`;
}

/** The search box above the full list: filters that list and the "Would lose silver" one. */
function craftSearch() {
    const search = $("craft-search");
    if (!search) return;
    // hides the rows that don't match and returns how many are left
    const filter = (id, q) => [...document.querySelectorAll(`#${id} tbody tr`)].filter(tr =>
        !(tr.hidden = !tr.cells[1].textContent.toLowerCase().includes(q))).length;
    search.oninput = () => {
        const q = search.value.trim().toLowerCase();
        if (document.querySelector("#craft-others table")) {
            const shown = filter("craft-others", q);
            $("craft-others").hidden = !shown;
            $("craft-none").hidden = shown > 0;
        }
        if ($("craft-losing")) $("losing-count").textContent = filter("craft-losing", q);
    };
}

/** Shows the view in the address: summary.html#crafting is the crafting one, anything else the storage value. */
function showView() {
    const crafting = location.hash === "#crafting";
    if (!$("crafting-view")) return;   // no scan yet
    $("crafting-view").hidden = !crafting;
    $("storage-view").hidden = crafting;
    document.querySelectorAll(".view-links a").forEach(a =>
        a.hash === (crafting ? "#crafting" : "#storage") ? a.setAttribute("aria-current", "true") : a.removeAttribute("aria-current"));
}
window.addEventListener("hashchange", showView);

function renderValue(box, data) {
    const rows = (data && data.rows) || [];
    if (!rows.length) {
        box.innerHTML = '<p class="empty">No scan yet. Upload a screenshot on the home page.</p>';
        return;
    }

    // most valuable first; items with no market price go to the bottom
    rows.sort((a, b) => (b.Value ?? -1) - (a.Value ?? -1));

    const total = rows.reduce((sum, r) => sum + (r.Value || 0), 0);
    const sellNowTotal = rows.reduce((sum, r) => sum + (r.SellNow == null ? 0 : r.SellNow * r.Quantity * AFTER_TAX), 0);
    const count = state => rows.filter(r => r.State === state).length;
    const unpriced = rows.filter(r => r.Value == null).length;
    const shot = screenshotInfo(data.screenshot);
    const pricedAt = data.pricedAt
        ? new Date(data.pricedAt).toLocaleString("en-US", { dateStyle: "medium", timeStyle: "short" }) : "";

    box.innerHTML = `
        <nav class="view-links" aria-label="Summary views">
            <a href="#storage">Storage value</a>
            <a href="#crafting">Can be crafted</a>
        </nav>

        <div id="crafting-view" hidden>${craftedHtml(data.crafted)}</div>

        <div id="storage-view">
        <div class="value-total">
            <span class="label">Total storage value</span>
            <span class="amount">${silver(total)} <small>silver</small></span>
            <span class="sub">Selling everything now: about ${silver(Math.round(sellNowTotal))} silver after tax</span>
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
            <table class="summary-table" id="storage-table">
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
        </div>
        </div>`;
    showView();
    craftSearch();

    // typing in the search box hides the rows whose item name doesn't match
    $("summary-search").oninput = e => {
        const q = e.target.value.toLowerCase();
        box.querySelectorAll("#storage-table tbody tr").forEach(tr =>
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
