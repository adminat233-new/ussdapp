// Headless entry point for the USSD relay server.
// Compiles the shipped CallServer.cs / Security.cs / NumberLease.cs unchanged so
// the wire protocol and state-file formats stay byte-compatible with the app.
// C# 5 / BCL only: builds with .NET Framework 4.0 csc.exe and runs on Mono.
using System;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;

namespace UssdApp
{
    internal static class Program
    {
        private static readonly ManualResetEvent StopEvent = new ManualResetEvent(false);
        private static CallServer _server;
        private static bool _verbose;

        private static int Main(string[] args)
        {
            Options o = Options.Parse(args);
            if (o.Help)
            {
                PrintHelp();
                return 0;
            }

            string home = o.Home;
            if (string.IsNullOrEmpty(home))
            {
                home = Path.DirectorySeparatorChar == '\\'
                    ? AppDomain.CurrentDomain.BaseDirectory.TrimEnd(Path.DirectorySeparatorChar)
                    : "/var/lib/ussd-relay";
            }
            try
            {
                Directory.CreateDirectory(home);
                Home.Set(home);
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine("relayd: cannot use home " + home + ": " + ex.Message);
                return 2;
            }

            _verbose = o.Verbose;
            RelayConfig c = RelayConfig.Load(o.ConfigFile);
            if (o.Policy != null) c.RelayPolicy = o.Policy;
            if (o.Allow != null) c.RelayAllow = o.Allow;
            if (o.Peers != null) c.RelayPeers = o.Peers;
            if (o.Advertise != null) c.RelayAdvertise = o.Advertise;
            if (o.Onion != null) c.RelayOnion = o.Onion;
            if (o.StoreKb > 0) c.RelayStoreKb = o.StoreKb;
            if (o.BandwidthKbps >= 0) c.RelayBandwidthKbps = o.BandwidthKbps;
            if (o.AutoMesh) c.RelayAutoMesh = true;
            if (o.CarryMail) c.RelayCarryMail = true;
            if (o.PortMap) c.RelayPortMap = true;
            if (o.Tls) c.RelayTls = true;
            if (o.DisplayName != null) c.DisplayName = o.DisplayName;

            CallServer s = new CallServer();
            _server = s;
            s.RelayName = string.IsNullOrEmpty(c.DisplayName) ? Environment.MachineName : c.DisplayName.Trim();
            string pol = c.RelayPolicy ?? "allowed";
            if (pol != "nobody" && pol != "everyone") pol = "allowed";
            s.RelayPolicy = pol;
            s.RelayAllow = c.RelayAllow ?? "";
            s.RelayLinks = c.RelayPeers ?? "";
            s.RelayAdvertise = c.RelayAdvertise ?? "";
            s.RelayStoreKb = c.RelayStoreKb > 0 ? c.RelayStoreKb : 2048;
            s.RelayBandwidthKbps = c.RelayBandwidthKbps > 0 ? c.RelayBandwidthKbps : 0;
            s.RelayAutoMesh = c.RelayAutoMesh;
            s.RelayOnion = CallServer.NormalizeOnion(c.RelayOnion);
            s.RelayCarryMail = c.RelayCarryMail;
            s.RelayPortMap = c.RelayPortMap;
            s.Log += delegate(string m) { Line(m); };

            if (!string.IsNullOrEmpty(o.ReleaseNumber))
            {
                Line("RELEASE " + o.ReleaseNumber + ": " +
                    (s.ReleaseLease(o.ReleaseNumber) ? "lease removed" : "no lease on file"));
            }

            int port = o.Port > 0 ? o.Port : CallServer.DEFAULT_PORT;
            bool useTls = c.RelayTls;
            if (!s.Start(port, useTls))
            {
                Console.Error.WriteLine("RELAY FAIL: could not start on port " + port +
                    (useTls
                        ? " with TLS (check " + Path.Combine(home, "relay_tls.pfx") +
                          " and USSD_RELAY_TLS_PFX_PASSWORD)"
                        : " (in use, or not permitted)"));
                return 3;
            }

            Line("RELAY UP port=" + port + " id=" + s.RelayId + " policy=" + pol +
                " transport=" + (s.UseTls ? "tls12" : "tcp") +
                " links=" + (s.RelayLinks.Length > 0 ? s.RelayLinks : "none") +
                " automesh=" + (s.RelayAutoMesh ? "on" : "off") +
                " store_kb=" + s.RelayStoreKb + " onion=" + s.RelayOnion +
                " carry_mail=" + (s.RelayCarryMail ? "on" : "off") + " home=" + home);

            if (s.MayLink())
            {
                Identity rk = s.RelayKey;
                Line("SEED LINE " + s.AdvertiseAddress() + "|" +
                    (rk == null ? "-" : rk.Fingerprint) + "|added " +
                    DateTime.Now.ToString("yyyy-MM-dd", System.Globalization.CultureInfo.InvariantCulture));
            }
            else
            {
                Line("SEED LINE none (relay_policy=nobody: this relay will not federate or seal)");
            }

            if (o.ServeTimeoutSeconds > 0)
            {
                Thread t = new Thread(delegate()
                {
                    StopEvent.WaitOne(o.ServeTimeoutSeconds * 1000);
                    StopEvent.Set();
                });
                t.IsBackground = true;
                t.Start();
            }

            Console.CancelKeyPress += delegate(object sender, ConsoleCancelEventArgs e)
            {
                e.Cancel = true;
                StopEvent.Set();
            };

            int tick = 0;
            while (!StopEvent.WaitOne(1000))
            {
                if (!_verbose) continue;
                if (++tick % 10 != 0) continue;
                Line("STATUS leases=" + s.LeaseCount + " links=" + s.LinkCount +
                    " remote=" + s.RemotePeerCount + " threads=" + ProcessThreadCount());
            }

            try { s.Stop(); } catch (Exception ex) { Line("STOP ERROR " + ex.Message); }
            Line("RELAY DOWN");
            return 0;
        }

        private static int ProcessThreadCount()
        {
            try { return System.Diagnostics.Process.GetCurrentProcess().Threads.Count; }
            catch { return -1; }
        }

        private static void Line(string m)
        {
            Console.Error.WriteLine(DateTime.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ") + " " + m);
        }

        private static void PrintHelp()
        {
            Console.Out.Write(
                "ussd-relayd - headless relay server for USSD Manager Pro\n" +
                "Usage: ussd-relayd [options]\n" +
                "  --home=<dir>                 state directory (default /var/lib/ussd-relay on Linux)\n" +
                "  --config=<file>              config file (default <home>/ussd_config.json)\n" +
                "  --port=<n>                   listen port (default 45675)\n" +
                "  --relay-policy=nobody|allowed|everyone\n" +
                "  --relay-allow=<numbers>      comma-separated allow list\n" +
                "  --relay-peers=host:port,...  federation peers\n" +
                "  --relay-advertise=<host:port> address to publish to peers\n" +
                "  --relay-onion=off|best|force\n" +
                "  --relay-carry-mail           store sealed mail for offline peers\n" +
                "  --relay-automesh             accept mesh suggestions from peers\n" +
                "  --relay-store-kb=<n>         mail store limit\n" +
                "  --relay-bandwidth-kbps=<n>   0 = uncapped\n" +
                "  --relay-tls                  require relay_tls.pfx in <home>\n" +
                "  --relay-port-map             accepted, but UPnP is not implemented in the daemon\n" +
                "  --release-number=<number>    release a stuck number lease, then serve\n" +
                "  --display-name=<name>        relay name shown to peers\n" +
                "  --verbose                    ten-second status lines\n" +
                "  --serve --serve-timeout=<s>  accepted for app-diagnostics compatibility\n" +
                "  --help\n" +
                "TLS password comes from USSD_RELAY_TLS_PFX_PASSWORD.\n" +
                "SIGINT/SIGTERM (or Ctrl+C) stops the server and exits 0.\n");
        }

        private sealed class Options
        {
            public string Home;
            public string ConfigFile;
            public int Port;
            public string Policy;
            public string Allow;
            public string Peers;
            public string Advertise;
            public string Onion;
            public string DisplayName;
            public string ReleaseNumber;
            public int StoreKb = -1;
            public int BandwidthKbps = -1;
            public bool AutoMesh;
            public bool CarryMail;
            public bool PortMap;
            public bool Tls;
            public bool Verbose;
            public bool Help;
            public int ServeTimeoutSeconds;

            public static Options Parse(string[] args)
            {
                Options o = new Options();
                foreach (string a in args)
                {
                    if (a == "--help" || a == "-h" || a == "/?") { o.Help = true; continue; }
                    if (a == "--verbose") { o.Verbose = true; continue; }
                    if (a == "--relay-automesh" || a == "--relay-autolink") { o.AutoMesh = true; continue; }
                    if (a == "--relay-carry-mail") { o.CarryMail = true; continue; }
                    if (a == "--relay-port-map") { o.PortMap = true; continue; }
                    if (a == "--relay-tls") { o.Tls = true; continue; }
                    if (a == "--serve") continue;

                    string k, v;
                    if (!Split(a, out k, out v))
                    {
                        Console.Error.WriteLine("relayd: ignoring unknown argument " + a);
                        continue;
                    }
                    if (k == "--home") o.Home = v;
                    else if (k == "--config") o.ConfigFile = v;
                    else if (k == "--port") o.Port = Int(v);
                    else if (k == "--relay-policy") o.Policy = v;
                    else if (k == "--relay-allow") o.Allow = v;
                    else if (k == "--relay-peers") o.Peers = v;
                    else if (k == "--relay-advertise") o.Advertise = v;
                    else if (k == "--relay-onion") o.Onion = v;
                    else if (k == "--relay-store-kb") o.StoreKb = Int(v);
                    else if (k == "--relay-bandwidth-kbps") o.BandwidthKbps = Int(v);
                    else if (k == "--display-name") o.DisplayName = v;
                    else if (k == "--release-number") o.ReleaseNumber = v;
                    else if (k == "--serve-timeout") o.ServeTimeoutSeconds = Int(v);
                    else Console.Error.WriteLine("relayd: ignoring unknown option " + k);
                }
                return o;
            }

            private static bool Split(string a, out string k, out string v)
            {
                k = "";
                v = "";
                int i = a.IndexOf('=');
                if (i <= 1) return false;
                k = a.Substring(0, i);
                v = a.Substring(i + 1);
                return true;
            }

            private static int Int(string s)
            {
                int n;
                return int.TryParse(s, out n) ? n : 0;
            }
        }

        // Same flat JSON shape AppConfig.Load reads in UssdApp.cs. Only relay
        // fields are carried over; the gateway never writes a config file.
        private sealed class RelayConfig
        {
            public string DisplayName = "";
            public string RelayPolicy = "allowed";
            public string RelayAllow = "";
            public string RelayPeers = "";
            public string RelayAdvertise = "";
            public string RelayOnion = "off";
            public bool RelayAutoMesh;
            public bool RelayCarryMail;
            public bool RelayPortMap;
            public bool RelayTls;
            public int RelayStoreKb = 2048;
            public int RelayBandwidthKbps;

            public static RelayConfig Load(string path)
            {
                RelayConfig c = new RelayConfig();
                if (string.IsNullOrEmpty(path)) path = Path.Combine(Home.Dir, "ussd_config.json");
                try
                {
                    if (!File.Exists(path)) return c;
                    string t = File.ReadAllText(path);
                    Match m;
                    m = Regex.Match(t, "\"display_name\"\\s*:\\s*\"([^\"]*)\""); if (m.Success) c.DisplayName = U(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_policy\"\\s*:\\s*\"([^\"]*)\""); if (m.Success) c.RelayPolicy = U(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_allow\"\\s*:\\s*\"([^\"]*)\""); if (m.Success) c.RelayAllow = U(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_peers\"\\s*:\\s*\"([^\"]*)\""); if (m.Success) c.RelayPeers = U(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_advertise\"\\s*:\\s*\"([^\"]*)\""); if (m.Success) c.RelayAdvertise = U(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_onion\"\\s*:\\s*\"([^\"]*)\""); if (m.Success) c.RelayOnion = U(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_automesh\"\\s*:\\s*(true|false)"); if (m.Success) c.RelayAutoMesh = m.Groups[1].Value == "true";
                    m = Regex.Match(t, "\"relay_carry_mail\"\\s*:\\s*(true|false)"); if (m.Success) c.RelayCarryMail = m.Groups[1].Value == "true";
                    m = Regex.Match(t, "\"relay_port_map\"\\s*:\\s*(true|false)"); if (m.Success) c.RelayPortMap = m.Groups[1].Value == "true";
                    m = Regex.Match(t, "\"relay_tls\"\\s*:\\s*(true|false)"); if (m.Success) c.RelayTls = m.Groups[1].Value == "true";
                    m = Regex.Match(t, "\"relay_store_kb\"\\s*:\\s*(\\d+)"); if (m.Success) c.RelayStoreKb = int.Parse(m.Groups[1].Value);
                    m = Regex.Match(t, "\"relay_bandwidth_kbps\"\\s*:\\s*(\\d+)"); if (m.Success) c.RelayBandwidthKbps = int.Parse(m.Groups[1].Value);
                }
                catch (Exception ex)
                {
                    Console.Error.WriteLine("relayd: config read failed (" + ex.Message + "); using defaults");
                }
                return c;
            }

            private static string U(string s)
            {
                if (s == null) return "";
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < s.Length; i++)
                {
                    if (s[i] == '\\' && i + 5 < s.Length && s[i + 1] == 'u')
                    {
                        int n;
                        if (int.TryParse(s.Substring(i + 2, 4), System.Globalization.NumberStyles.HexNumber,
                            System.Globalization.CultureInfo.InvariantCulture, out n))
                        {
                            b.Append((char)n);
                            i += 5;
                            continue;
                        }
                    }
                    b.Append(s[i]);
                }
                return b.ToString();
            }
        }
    }
}
