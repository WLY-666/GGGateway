using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

// One process per application-owned account. The only transport is the parent process's
// redirected pipes. There is no debugging endpoint or access to external browser profiles.
sealed class LoginWindow : Form
{
    const string Studio = "https://aistudio.google.com";
    const string Rpc = "https://alkalimakersuite-pa.clients6.google.com/$rpc/google.internal.alkali.applications.makersuite.v1.MakerSuiteService/GenerateContent";
    readonly WebView2 view = new WebView2 { Dock = DockStyle.Fill };
    readonly JavaScriptSerializer json = new JavaScriptSerializer { MaxJsonLength = 2000000 };
    readonly StreamReader input = new StreamReader(Console.OpenStandardInput(), Encoding.UTF8);
    readonly StreamWriter output = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)) { AutoFlush = true };
    readonly Label note = new Label { AutoSize = true, Padding = new Padding(5, 7, 5, 4), Text = LoginHint };
    readonly Button done = new Button { AutoSize = true, Text = "完成登录" };
    readonly Button retry = new Button { AutoSize = true, Text = "重新打开登录页" };
    readonly Button browser = new Button { AutoSize = true, Text = "用默认浏览器打开" };
    readonly Timer loadTimer = new Timer { Interval = 15000 };
    const string LoginHint = "登录并打开 AI Studio 后，点击「完成登录」。";
    readonly string directory;
    TaskCompletionSource<bool> dialog;
    bool exiting;
    CoreWebView2 Web => view.CoreWebView2;

    LoginWindow(string folder)
    {
        directory = folder;
        Text = "GGGateway   ·   Google AI Studio";
        SuspendLayout();
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Microsoft YaHei UI", 10);
        var bar = new FlowLayoutPanel {
            Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
            WrapContents = true, Padding = new Padding(6)
        };
        bar.Controls.Add(done); bar.Controls.Add(retry); bar.Controls.Add(browser); bar.Controls.Add(note);
        Controls.Add(view); Controls.Add(bar);
        bar.ClientSizeChanged += (s, e) => {
            int width = Math.Max(1, bar.ClientSize.Width - bar.Padding.Horizontal - note.Margin.Horizontal);
            if (note.MaximumSize.Width != width) note.MaximumSize = new Size(width, 0);
        };
        ResumeLayout(true);
        Load += (s, e) => {
            var area = Screen.FromControl(this).WorkingArea;
            int w = Math.Min(1040 * DeviceDpi / 96, area.Width);
            int h = Math.Min(780 * DeviceDpi / 96, area.Height);
            MinimumSize = new Size(Math.Min(w, 480 * DeviceDpi / 96), Math.Min(h, 360 * DeviceDpi / 96));
            Bounds = new Rectangle(area.Left + (area.Width - w) / 2, area.Top + (area.Height - h) / 2, w, h);
        };
        retry.Click += (s, e) =>
        {
            if (dialog == null || Web == null) return;
            Web.Stop(); OpenLoginPage();
        };
        browser.Click += (s, e) =>
        {
            try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(Studio) { UseShellExecute = true }); }
            catch { note.Text = "无法打开默认浏览器，请手动访问 aistudio.google.com。"; }
        };
        loadTimer.Tick += (s, e) =>
        {
            loadTimer.Stop();
            ShowStatus("slow", "页面等待超时。可以重新打开登录页，或用默认浏览器访问。");
        };
        done.Click += async (s, e) =>
        {
            done.Enabled = false;
            try
            {
                if (AtStudio() && (await Web.CookieManager.GetCookiesAsync(Rpc)).Any(c =>
                        c.Name == "SAPISID" || c.Name == "__Secure-1PAPISID" || c.Name == "__Secure-3PAPISID"))
                    dialog?.TrySetResult(true);
                else note.Text = "还未登录。请先在当前窗口进入 Google AI Studio。";
            }
            catch { note.Text = "暂时无法确认登录，请重试。"; }
            finally { done.Enabled = true; }
        };
        FormClosing += (s, e) =>
        {
            if (!exiting && e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true; Hide(); dialog?.TrySetResult(false);
            }
        };
    }
    void ShowStatus(string code, string message)
    {
        if (!Visible || dialog == null) return;
        note.Text = message;
        try
        {
            // Fixed event codes only. Do not record URL or authentication material.
            File.AppendAllText(Path.Combine(directory, "login-navigation.log"),
                DateTime.UtcNow.ToString("O") + " " + code + Environment.NewLine);
        }
        catch (IOException) { }
        catch (UnauthorizedAccessException) { }
    }

    void OpenLoginPage()
    {
        note.Text = "正在打开 Google 登录页…";
        loadTimer.Stop(); loadTimer.Start();
        Web.Navigate(Studio + "/");
    }

    bool AtStudio() => Uri.TryCreate(Web.Source, UriKind.Absolute, out var u) && u.GetLeftPart(UriPartial.Authority) == Studio;

    [STAThread]
    static void Main(string[] args)
    {
        if (args.Length != 2 || !Guid.TryParseExact(args[1], "D", out var id) || !Path.IsPathRooted(args[0])) return;
        Application.EnableVisualStyles();
        using (var window = new LoginWindow(Path.Combine(args[0], id.ToString("D"))))
        {
            var handle = window.Handle;
            window.BeginInvoke(new Action(window.Run));
            Application.Run();
        }
    }
    async void Run()
    {
        try
        {
            var env = await CoreWebView2Environment.CreateAsync(null, directory);
            await view.EnsureCoreWebView2Async(env);
            Web.Settings.IsPasswordAutosaveEnabled = false;
            Web.Settings.IsGeneralAutofillEnabled = false;
            Web.Settings.AreDevToolsEnabled = false;
            Web.Settings.IsWebMessageEnabled = false;
            Web.PermissionRequested += (s, e) => e.State = CoreWebView2PermissionState.Deny;
            Web.DownloadStarting += (s, e) => e.Cancel = true;
            Web.NavigationStarting += (s, e) =>
            {
                e.Cancel = !AllowedNavigation(e.Uri);
                if (e.Cancel)
                {
                    loadTimer.Stop();
                    ReportBlocked(e.Uri);
                }
                else if (Visible && dialog != null) { loadTimer.Stop(); loadTimer.Start(); }
            };
            Web.NavigationCompleted += (s, e) =>
            {
                if (e.WebErrorStatus == CoreWebView2WebErrorStatus.OperationCanceled) return;
                loadTimer.Stop();
                if (e.IsSuccess) ShowStatus("navigation_ok", LoginHint);
                else ShowStatus("navigation_" + e.WebErrorStatus, "页面加载失败（" + e.WebErrorStatus + "）。请重试。");
            };
            Web.ProcessFailed += (s, e) =>
            {
                loadTimer.Stop();
                ShowStatus("webview_" + e.ProcessFailedKind, "内嵌网页进程出错。请关闭登录窗口后重试。");
            };
            Web.NewWindowRequested += (s, e) =>
            {
                e.Handled = true;
                if (!Visible || dialog == null) return;
                if (AllowedNavigation(e.Uri)) Web.Navigate(e.Uri);
                else ReportBlocked(e.Uri);
            };
            var script = File.ReadAllText(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "playground-hook.js"));
            await Web.AddScriptToExecuteOnDocumentCreatedAsync("if(window === window.top && location.origin === \"https://aistudio.google.com\") {\n" + script + "\n}");
            while (true)
            {
                string line = await input.ReadLineAsync();
                if (line == null) break;
                try
                {
                    var request = json.Deserialize<Dictionary<string, object>>(line);
                    var result = await Dispatch(request);
                    output.WriteLine(json.Serialize(result));
                }
                catch (Exception)
                {
                    output.WriteLine(json.Serialize(new { error = "网页操作未完成，请确认网络和 AI Studio 登录状态。" }));
                }
            }
        }
        catch (Exception)
        {
            try { output.WriteLine(json.Serialize(new { error = "无法初始化 WebView2，请安装或更新 Microsoft Edge WebView2 Runtime。" })); } catch { }
        }
        finally { exiting = true; loadTimer.Dispose(); view.Dispose(); Application.ExitThread(); }
    }

    void ReportBlocked(string url)
    {
        var destination = "non-https";
        if (Uri.TryCreate(url, UriKind.Absolute, out var uri) && uri.Scheme == Uri.UriSchemeHttps)
        {
            // Use only a small public host classification, never account-specific subdomains or OAuth parameters.
            var host = uri.IdnHost.ToLowerInvariant();
            destination = host == "google.com" || host.EndsWith(".google.com", StringComparison.Ordinal)
                ? "google-nonstandard-port"
                : host == "www.gstatic.com" || host == "www.recaptcha.net" || host == "recaptcha.net"
                    ? host
                    : "other-https";
        }
        ShowStatus("navigation_blocked " + destination, "客户端拦截了不受信任的跳转。请用默认浏览器打开。");
    }

    static bool AllowedNavigation(string url)
    {
        if (Allowed(url) || url == "about:blank") return true;
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != "https" ||
            !uri.IsDefaultPort || !String.IsNullOrEmpty(uri.UserInfo)) return false;
        var host = uri.IdnHost.ToLowerInvariant();
        return (host == "www.gstatic.com" || host == "www.recaptcha.net" || host == "recaptcha.net")
            && uri.AbsolutePath.StartsWith("/recaptcha/", StringComparison.Ordinal);
    }

    static bool Allowed(string url)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != "https" || !uri.IsDefaultPort) return false;
        return uri.Host == "google.com" || uri.Host.EndsWith(".google.com", StringComparison.OrdinalIgnoreCase);
    }
    async Task<string> Header(string uri) =>
        String.Join("; ", (await Web.CookieManager.GetCookiesAsync(uri)).Select(c => c.Name + "=" + c.Value));

    async Task<object> Dispatch(Dictionary<string, object> r)
    {
        var op = (string)r["op"];
        if (op == "check") return new { version = Web.Environment.BrowserVersionString };
        if (op == "seed")
        {
            foreach (Dictionary<string, object> row in (System.Collections.IEnumerable)r["rows"])
            {
                var domain = (string)row["domain"];
                if (!Allowed("https://" + domain.TrimStart('.') + "/")) throw new InvalidDataException();
                var c = Web.CookieManager.CreateCookie((string)row["name"], (string)row["content"], domain, (string)row["path"]);
                c.IsSecure = (bool)row["secure"];
                c.IsHttpOnly = (bool)row["httpOnly"];
                if (row.TryGetValue("expires", out var expiry) && expiry != null)
                    c.Expires = DateTimeOffset.FromUnixTimeSeconds(Convert.ToInt64(expiry)).UtcDateTime;
                else if ((bool)r["remember"]) c.Expires = DateTime.UtcNow.AddDays(30);
                if (row.TryGetValue("sameSite", out var site) && Enum.TryParse<CoreWebView2CookieSameSiteKind>(site as string, true, out var policy))
                    c.SameSite = policy;
                if (c.Expires.Year > 1970 && c.Expires < DateTime.UtcNow) Web.CookieManager.DeleteCookie(c);
                else Web.CookieManager.AddOrUpdateCookie(c);
            }
            return new { ok = true };
        }
        if (op == "login")
        {
            dialog = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            Show(); Activate(); OpenLoginPage();
            bool ok = await dialog.Task; loadTimer.Stop(); Hide(); dialog = null;
            if (!ok) return new { error = "已取消登录" };
        }
        object meta = null;
        if (op == "sign")
        {
            var target = (string)r["url"];
            if (!target.StartsWith(Studio + "/", StringComparison.Ordinal)) throw new InvalidDataException();
            if ((bool)r["reload"] || !AtStudio() || !Web.Source.Contains("/prompts/"))
            {
                Web.Navigate(target);
                await Task.Delay(400);
            }
            for (int n = 0; n < 120; n++)
            {
                if (AtStudio() && await Web.ExecuteScriptAsync("!!(window.__ggSignerBridge && window.__ggSignerBridge.status().isPromptsPage)") == "true") break;
                await Task.Delay(200);
            }
            if (!AtStudio()) return new { error = "请重新登录并确认 AI Studio 可用。" };
            string key = "ggResult" + Guid.NewGuid().ToString("N");
            string expr = "(async()=>{try{const b=window.__ggSignerBridge;if(!b.status().signerReady || " +
                json.Serialize(r["reload"]) + ") await b.bootstrap(" + json.Serialize(r["reload"]) + ");window." + key +
                "=await b.signDigest(" + json.Serialize((string)r["digest"]) + ");}catch(e){window." + key + "=false;}})()";
            await Web.ExecuteScriptAsync(expr);
            for (int i = 0; i < 200 && AtStudio(); i++)
            {
                await Task.Delay(180);
                string value = await Web.ExecuteScriptAsync("(()=>{const v=window." + key + ";delete window." + key + ";return v})()");
                if (value == "false") break;
                if (value != "null") { meta = json.DeserializeObject(value); break; }
            }
            if (meta == null) return new { error = "AI Studio 未能完成请求，请检查账号权限或重新登录。" };
        }
        else if (op == "material" || op == "login")
        {
            if (AtStudio()) meta = json.DeserializeObject(await Web.ExecuteScriptAsync("window.__ggSignerBridge?.status()"));
        }
        else throw new InvalidDataException();
        return new { upstream = await Header(Rpc), studio = await Header(Studio), agent = Web.Settings.UserAgent, meta };
    }
}
