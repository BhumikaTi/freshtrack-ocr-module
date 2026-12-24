(function () {
  var cfg = window.FRESHTRACK_CONFIG;
  var client = window.supabase.createClient(cfg.supabaseUrl, cfg.supabaseAnonKey, {
    auth: { persistSession: true, autoRefreshToken: true }
  });

  function fail(error) {
    var message = error && error.message ? error.message : "Something went wrong";
    if (error && error.code === "42501") message = "Admin access required";
    throw new Error(message);
  }

  async function rpc(name, args) {
    var res = await client.rpc(name, args || {});
    if (res.error) fail(res.error);
    return res.data;
  }

  async function isAdmin() {
    return (await rpc("is_admin")) === true;
  }

  async function signIn(email, password) {
    var res = await client.auth.signInWithPassword({ email: email, password: password });
    if (res.error) fail(res.error);
    if (!(await isAdmin())) {
      await client.auth.signOut();
      throw new Error("This account is not an admin.");
    }
    return res.data.user;
  }

  async function restoreSession() {
    var res = await client.auth.getSession();
    if (!res.data || !res.data.session) return null;
    if (!(await isAdmin())) {
      await client.auth.signOut();
      return null;
    }
    return res.data.session.user;
  }

  async function signOut() {
    await client.auth.signOut();
  }

  var categories = {
    list: async function () {
      var res = await client.from("categories").select("*").order("name");
      if (res.error) fail(res.error);
      return res.data;
    },
    add: async function (name, days) {
      var res = await client.from("categories").insert({ name: name, default_shelf_life_days: days });
      if (res.error) fail(res.error);
    },
    update: async function (id, fields) {
      var res = await client.from("categories").update(fields).eq("id", id);
      if (res.error) fail(res.error);
    },
    remove: async function (id) {
      var res = await client.from("categories").delete().eq("id", id);
      if (res.error) fail(res.error);
    }
  };

  window.AdminApi = {
    signIn: signIn,
    signOut: signOut,
    restoreSession: restoreSession,
    overview: function () { return rpc("admin_get_overview_stats"); },
    users: function () { return rpc("admin_list_users"); },
    households: function () { return rpc("admin_list_households"); },
    logs: function (limit) { return rpc("admin_list_system_logs", { p_limit: limit || 50 }); },
    categories: categories
  };
})();