(function () {
  var api = window.AdminApi;
  var loginView = document.getElementById("loginView");
  var appView = document.getElementById("appView");
  var content = document.getElementById("content");
  var message = document.getElementById("message");
  var current = "overview";

  function el(tag, text, attrs) {
    var node = document.createElement(tag);
    if (text !== undefined && text !== null) node.textContent = text;
    if (attrs) Object.keys(attrs).forEach(function (key) { node.setAttribute(key, attrs[key]); });
    return node;
  }

  function when(value) {
    return value ? new Date(value).toLocaleString() : "";
  }

  function show(authenticated) {
    loginView.hidden = authenticated;
    appView.hidden = !authenticated;
    if (authenticated) load(current);
  }

  function setMessage(text) {
    message.textContent = text || "";
  }

  function table(columns, rows) {
    if (!rows.length) return el("p", "Nothing here yet.", { class: "empty" });
    var t = el("table");
    var head = el("tr");
    columns.forEach(function (c) { head.appendChild(el("th", c.label)); });
    t.appendChild(head);
    rows.forEach(function (row) {
      var tr = el("tr");
      columns.forEach(function (c) {
        var value = c.value(row);
        tr.appendChild(el("td", value === null || value === undefined ? "" : String(value)));
      });
      t.appendChild(tr);
    });
    return t;
  }

  var OVERVIEW = [
    ["total_users", "Users"], ["total_admins", "Admins"], ["total_households", "Households"],
    ["users_in_households", "Users in households"], ["total_products", "Products"],
    ["personal_products", "Personal products"], ["shared_products", "Shared products"],
    ["total_shopping_items", "Shopping items"], ["active_categories", "Active categories"],
    ["total_logs", "Log entries"]
  ];

  async function renderOverview() {
    var stats = await api.overview();
    var wrap = el("div", null, { class: "cards" });
    OVERVIEW.forEach(function (item) {
      var card = el("div", null, { class: "card" });
      card.appendChild(el("div", stats[item[0]], { class: "value" }));
      card.appendChild(el("div", item[1], { class: "label" }));
      wrap.appendChild(card);
    });
    content.replaceChildren(wrap);
  }

  async function renderUsers() {
    var rows = await api.users();
    content.replaceChildren(table([
      { label: "Email", value: function (r) { return r.email; } },
      { label: "Joined", value: function (r) { return when(r.created_at); } },
      { label: "Last sign in", value: function (r) { return when(r.last_sign_in_at); } },
      { label: "Admin", value: function (r) { return r.is_admin ? "Yes" : ""; } },
      { label: "Household", value: function (r) { return r.household_name; } },
      { label: "Role", value: function (r) { return r.household_role; } }
    ], rows));
  }

  async function renderHouseholds() {
    var rows = await api.households();
    content.replaceChildren(table([
      { label: "Name", value: function (r) { return r.name; } },
      { label: "Created by", value: function (r) { return r.creator_email; } },
      { label: "Members", value: function (r) { return r.member_count; } },
      { label: "Products", value: function (r) { return r.product_count; } },
      { label: "Shopping items", value: function (r) { return r.shopping_item_count; } },
      { label: "Created", value: function (r) { return when(r.created_at); } }
    ], rows));
  }

  async function renderLogs() {
    var rows = await api.logs(100);
    content.replaceChildren(table([
      { label: "When", value: function (r) { return when(r.created_at); } },
      { label: "Event", value: function (r) { return r.event_type; } },
      { label: "By", value: function (r) { return r.actor_email; } },
      { label: "Target", value: function (r) { return r.target_type; } },
      { label: "Details", value: function (r) { return JSON.stringify(r.details); } }
    ], rows));
  }

  function parseDays(text) {
    var trimmed = text.trim();
    if (trimmed === "") return null;
    var n = Number(trimmed);
    if (!Number.isInteger(n) || n <= 0) throw new Error("Shelf life must be a whole number above 0, or empty.");
    return n;
  }

  async function guarded(action) {
    try {
      setMessage("");
      await action();
      await load("categories");
    } catch (e) {
      setMessage(e.message);
    }
  }

  async function renderCategories() {
    var rows = await api.categories.list();

    var addName = el("input", null, { placeholder: "New category", maxlength: "40" });
    var addDays = el("input", null, { placeholder: "Shelf life (days)", inputmode: "numeric" });
    var addBtn = el("button", "Add category", { class: "primary" });
    addBtn.addEventListener("click", function () {
      guarded(async function () {
        var name = addName.value.trim();
        if (!name) throw new Error("Enter a category name.");
        await api.categories.add(name, parseDays(addDays.value));
      });
    });
    var bar = el("div", null, { class: "toolbar" });
    [addName, addDays, addBtn].forEach(function (n) { bar.appendChild(n); });

    var t = el("table");
    var head = el("tr");
    ["Name", "Default shelf life (days)", "Active", "", ""].forEach(function (h) { head.appendChild(el("th", h)); });
    t.appendChild(head);

    rows.forEach(function (row) {
      var tr = el("tr");
      var name = el("input", null, { maxlength: "40" });
      name.value = row.name;
      var days = el("input", null, { inputmode: "numeric" });
      days.value = row.default_shelf_life_days === null ? "" : row.default_shelf_life_days;
      var active = el("input", null, { type: "checkbox" });
      active.checked = row.is_active;
      var save = el("button", "Save", { class: "primary" });
      var del = el("button", "Delete", { class: "danger" });

      save.addEventListener("click", function () {
        guarded(async function () {
          var newName = name.value.trim();
          if (!newName) throw new Error("Name cannot be empty.");
          await api.categories.update(row.id, {
            name: newName,
            default_shelf_life_days: parseDays(days.value),
            is_active: active.checked
          });
        });
      });
      del.addEventListener("click", function () {
        if (!window.confirm("Delete " + row.name + "?")) return;
        guarded(function () { return api.categories.remove(row.id); });
      });

      [name, days, active, save, del].forEach(function (node) {
        var td = el("td");
        td.appendChild(node);
        tr.appendChild(td);
      });
      t.appendChild(tr);
    });

    content.replaceChildren(bar, t);
  }

  var VIEWS = {
    overview: renderOverview, users: renderUsers, households: renderHouseholds,
    categories: renderCategories, logs: renderLogs
  };

  async function load(tab) {
    current = tab;
    document.querySelectorAll("#tabs button").forEach(function (b) {
      b.classList.toggle("active", b.dataset.tab === tab);
    });
    try {
      setMessage("");
      await VIEWS[tab]();
    } catch (e) {
      content.replaceChildren();
      setMessage(e.message);
    }
  }

  document.getElementById("tabs").addEventListener("click", function (e) {
    var tab = e.target.dataset && e.target.dataset.tab;
    if (tab) load(tab);
  });

  document.getElementById("signOut").addEventListener("click", async function () {
    await api.signOut();
    show(false);
  });

  document.getElementById("loginForm").addEventListener("submit", async function (e) {
    e.preventDefault();
    var error = document.getElementById("loginError");
    error.textContent = "";
    try {
      await api.signIn(
        document.getElementById("loginEmail").value.trim(),
        document.getElementById("loginPassword").value
      );
      document.getElementById("loginPassword").value = "";
      show(true);
    } catch (err) {
      error.textContent = err.message;
    }
  });

  api.restoreSession().then(function (user) { show(!!user); }, function () { show(false); });
})();