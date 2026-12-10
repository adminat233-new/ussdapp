using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Threading;

namespace UssdApp
{
    // =====================================================================
    // Transport seam.
    //
    // The app used to assume "the relay is the network". That assumption is
    // what makes a single static hop unavoidable, and it is what a LoRa or
    // Reticulum link would have to fight. This file replaces the assumption
    // with an interface: a transport declares what it can carry, and a router
    // chooses a route by capability instead of by hard-coded preference.
    //
    // Rules the router encodes (from docs/ROADMAP_voip_future.md §10):
    //   - a frame bigger than MaxFrameBytes never goes that way;
    //   - media-class payloads need a bitrate floor; radio transports report
    //     their ceiling and get text only;
    //   - a transport with RequiresConsent is used only after the user opted
    //     in, because it means "my node carries strangers' traffic";
    //   - the relay is always registered and is the last resort, so switching
    //     this seam on cannot cost delivery: a refused direct send falls back
    //     to it in VoipService.LineOut().
    // =====================================================================

    public enum PayloadClass { Text, Control, Media }

    public interface ITransport
    {
        string Name { get; }                  // "relay", "lan", "mesh", "rns"
        int MaxFrameBytes { get; }            // 0 = unknown / unlimited
        int BitRate { get; }                  // bits/sec, 0 = unknown
        bool RequiresConsent { get; }         // radio: my node carries for others
        bool Ready { get; }
        string LastError { get; }

        // false = this transport could not take it (route unavailable).
        bool Send(string to, byte[] frame);

        // Raised with (from, payload) when a frame arrives.
        event Action<string, byte[]> Frame;
    }

    // WiFi-mesh multi-hop seen through the seam. Send goes through the sealed
    // onion hop layer; inbound is fed by VoipService's WifiMesh handler too.
    // Purely additive: it only takes a send when a mesh route exists, and the
    // router falls back automatically. Consent is the explicit wifi_mesh
    // opt-in; without it this transport simply isn't registered.
    public sealed class WifiMeshTransport : ITransport
    {
        public event Action<string, byte[]> Frame;

        private readonly WifiMeshNode _node;
        private string _error = "";

        public WifiMeshTransport(WifiMeshNode node)
        {
            _node = node;
            if (_node != null)
                _node.Frame += delegate(string from, string payload)
                {
                    Action<string, byte[]> h = Frame;
                    if (h != null) h(from, Encoding.UTF8.GetBytes(payload ?? ""));
                };
        }

        public string Name { get { return "wifi-mesh"; } }
        public int MaxFrameBytes { get { return WifiMesh.MaxFrameBytes; } }
        public int BitRate { get { return 0; } }      // unknown, don't claim speed
        public bool RequiresConsent { get { return false; } } // wifi_mesh itself is opt-in
        public bool Ready { get { return _node != null && _node.Ready; } }
        public string LastError { get { return _error; } }

        public bool Send(string to, byte[] frame)
        {
            try
            {
                if (_node == null || frame == null || frame.Length == 0) return false;
                if (frame.Length > MaxFrameBytes) { _error = "frame exceeds mesh frame ceiling"; return false; }
                bool ok = _node.Send(to ?? "", Encoding.UTF8.GetString(frame));
                _error = ok ? "" : "no WiFi-mesh route";
                return ok;
            }
            catch (Exception ex) { _error = ex.Message; return false; }
        }
    }

    // The existing store-and-forward relay, seen through the seam. It owns no
    // new logic - VoipService already holds the connection and the sealing.
    public sealed class RelayTransport : ITransport
    {
        public event Action<string, byte[]> Frame;

        private readonly Func<string, byte[], bool> _send;
        private readonly Func<bool> _ready;
        private string _error = "";

        public RelayTransport(Func<string, byte[], bool> send, Func<bool> ready)
        {
            _send = send;
            _ready = ready;
        }

        public string Name { get { return "relay"; } }
        public int MaxFrameBytes { get { return 0; } }        // relay already chunks
        public int BitRate { get { return 0; } }              // unknown, treat as fast
        public bool RequiresConsent { get { return false; } }
        public bool Ready { get { return _ready != null && _ready(); } }
        public string LastError { get { return _error; } }

        public bool Send(string to, byte[] frame)
        {
            try
            {
                if (_send == null) return false;
                return _send(to, frame);
            }
            catch (Exception ex) { _error = ex.Message; return false; }
        }

        // Called by the relay client when a sealed line arrives.
        public void Inject(string from, byte[] payload)
        {
            Action<string, byte[]> h = Frame;
            if (h != null) h(from, payload);
        }
    }

    // =====================================================================
    // MiFi / Wi-Fi fallback route.
    //
    // A MiFi box is not a magic transport API. Its useful property is that it
    // owns a real IP interface: when the chosen relay/VoIP path and the LAN
    // mesh are both dead, the app can force the relay socket onto that
    // interface instead of waiting for Windows to pick a route that is failing.
    // This helper only decides and describes. The relay client does the bind;
    // VoipService owns the watchdog. Nothing here auto-activates: the user has
    // to opt in; the gateway itself is discovered from the active Windows
    // route (or typed in by the user) and is never assumed from a model.
    //
    // Encryption is stated separately from reachability. Chat is already
    // sealed end to end before it reaches LineOut, and call media keeps its
    // call key. When requireTls is true the fallback relay address is forced
    // to tls://, so the socket itself is authenticated too. A plain fallback
    // is allowed only when the user turns that requirement off, and the
    // decision then says "app-level sealing only" rather than claiming TLS.
    // =====================================================================
    public static class MifiRoute
    {
        public sealed class Decision
        {
            public bool Use;
            public string Address = "";
            public string LocalIp = "";
            public string GatewayIp = "";
            public string InterfaceName = "";
            public string Why = "";
            public bool TransportTls;

            public string Encryption
            {
                get
                {
                    return TransportTls
                        ? "TLS 1.2 relay socket plus existing app sealing"
                        : "app-level sealing only (relay socket is not TLS)";
                }
            }
        }

        public static string GatewayHost(string mifiIp)
        {
            if (string.IsNullOrEmpty(mifiIp)) return "";
            string s = mifiIp.Trim();
            if (s.Length == 0) return "";
            if (!s.Contains("://")) s = "http://" + s;
            try
            {
                Uri u = new Uri(s);
                if (u.HostNameType == UriHostNameType.IPv4 || u.HostNameType == UriHostNameType.Dns)
                    return u.Host;
            }
            catch { }
            return "";
        }

        public static bool IsTlsAddress(string address)
        {
            if (string.IsNullOrEmpty(address)) return false;
            return address.StartsWith("tls://", StringComparison.OrdinalIgnoreCase) ||
                   address.StartsWith("ssl://", StringComparison.OrdinalIgnoreCase);
        }

        public static string NormalizeRelayAddress(string address, bool requireTls)
        {
            string s = address == null ? "" : address.Trim();
            if (s.Length == 0 || !requireTls || IsTlsAddress(s)) return s;
            return "tls://" + s;
        }

        // Find the local IPv4 address of the NIC whose default gateway is the
        // chosen MiFi/Wi-Fi box. Binding the relay socket to that address makes
        // the choice explicit instead of hoping Windows picks the right table.
        // A DHCP server address is accepted as a fallback because some cellular
        // adapters expose their upstream box that way instead of as a gateway.
        public static string LocalIpForGateway(string gatewayIp, out string interfaceName)
        {
            interfaceName = "";
            if (string.IsNullOrEmpty(gatewayIp)) return "";
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni == null || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Tunnel) continue;
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    IPInterfaceProperties props = ni.GetIPProperties();
                    if (props == null) continue;
                    bool gatewayMatch = false;
                    foreach (GatewayIPAddressInformation gw in props.GatewayAddresses)
                        if (gw != null && gw.Address != null &&
                            string.Equals(gw.Address.ToString(), gatewayIp, StringComparison.OrdinalIgnoreCase))
                        { gatewayMatch = true; break; }
                    if (!gatewayMatch)
                        foreach (IPAddress dhcp in props.DhcpServerAddresses)
                            if (dhcp != null &&
                                string.Equals(dhcp.ToString(), gatewayIp, StringComparison.OrdinalIgnoreCase))
                            { gatewayMatch = true; break; }
                    if (!gatewayMatch) continue;
                    foreach (UnicastIPAddressInformation u in props.UnicastAddresses)
                    {
                        if (u == null || u.Address == null || u.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        if (u.Address.ToString() == "0.0.0.0" || u.Address.ToString().StartsWith("169.254.")) continue;
                        interfaceName = ni.Name;
                        return u.Address.ToString();
                    }
                }
            }
            catch { }
            return "";
        }

        // A MiFi that answers with any HTTP status is reachable; many require
        // login and answer 401, which still proves the gateway is there.
        public static bool GatewayReachable(string mifiIp, int timeoutMs)
        {
            string host = GatewayHost(mifiIp);
            if (host.Length == 0) return false;
            string url = mifiIp.Trim();
            if (!url.Contains("://")) url = "http://" + url;
            url = url.TrimEnd('/') + "/";
            try
            {
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(url);
                req.Method = "GET";
                req.Timeout = timeoutMs <= 0 ? 3000 : timeoutMs;
                req.ReadWriteTimeout = req.Timeout;
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse()) return true;
            }
            catch (WebException wex)
            {
                return wex.Response is HttpWebResponse;   // 401/403 still proves reachability
            }
            catch { return false; }
        }

        public static Decision Decide(bool enabled, bool relayReady, bool lanPeerKnown,
                                      bool gatewayReachable, string primaryRelay,
                                      string fallbackRelay, string localIp,
                                      string gatewayIp, string interfaceName, bool requireTls)
        {
            Decision d = new Decision();
            d.GatewayIp = gatewayIp ?? "";
            d.InterfaceName = interfaceName ?? "";
            d.LocalIp = localIp ?? "";
            if (!enabled) { d.Why = "MiFi fallback is off (opt-in)"; return d; }
            if (relayReady) { d.Why = "the primary relay is connected and registered"; return d; }
            if (lanPeerKnown) { d.Why = "a LAN peer is already reachable"; return d; }
            if (!gatewayReachable) { d.Why = "the MiFi/Wi-Fi gateway did not answer"; return d; }
            if (d.LocalIp.Length == 0) { d.Why = "no local address was found on the MiFi interface"; return d; }
            string target = string.IsNullOrEmpty(fallbackRelay) ? primaryRelay : fallbackRelay;
            if (string.IsNullOrEmpty(target)) { d.Why = "no relay address is configured for the fallback route"; return d; }
            d.Address = NormalizeRelayAddress(target, requireTls);
            d.TransportTls = IsTlsAddress(d.Address);
            d.Use = true;
            d.Why = "the primary relay and LAN mesh are unavailable, but " +
                    (d.InterfaceName.Length > 0 ? d.InterfaceName + " (" : "the MiFi/Wi-Fi interface (") +
                    d.GatewayIp + ") answered; using " + d.Address + " - " + d.Encryption + ".";
            return d;
        }
    }

    // =====================================================================
    // Passive network discovery.
    //
    // The old app had one hard-coded gateway, which only worked for one model
    // of MiFi on one subnet. This reads what Windows already knows: the active
    // IPv4 interfaces, their default gateways (or DHCP server where the cellular
    // adapter does not publish a gateway), and the route metric when WMI can
    // provide it. Nothing here opens a socket, changes a route, or registers a
    // relay - it only produces candidates the UI and the opt-in fallback use.
    // A candidate is called "MiFi" only after the user chooses that route;
    // an ordinary Wi-Fi router is still just a Wi-Fi candidate.
    // =====================================================================
    public sealed class NetworkCandidate
    {
        public string InterfaceName = "";
        public string InterfaceId = "";
        public string InterfaceKind = "";
        public string GatewayIp = "";
        public string LocalIp = "";
        public int Metric = 9999;
        public int TypeRank = 0;

        public string Display
        {
            get
            {
                string s = string.IsNullOrEmpty(InterfaceKind) ? "network" : InterfaceKind;
                if (!string.IsNullOrEmpty(LocalIp)) s += " " + LocalIp;
                if (!string.IsNullOrEmpty(GatewayIp)) s += " -> " + GatewayIp;
                if (!string.IsNullOrEmpty(InterfaceName)) s += " [" + InterfaceName + "]";
                return s;
            }
        }
    }

    public static class NetworkDiscovery
    {
        public static string HostName()
        {
            try
            {
                string h = Dns.GetHostName();
                if (!string.IsNullOrWhiteSpace(h)) return h;
            }
            catch { }
            try { return Environment.MachineName ?? ""; }
            catch { return ""; }
        }

        private static bool IsVirtualOrVpn(NetworkInterface ni)
        {
            if (ni == null) return true;
            if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback ||
                ni.NetworkInterfaceType == NetworkInterfaceType.Tunnel) return true;
            string hay = ((ni.Name ?? "") + " " + (ni.Description ?? "")).ToLowerInvariant();
            string[] skip = new string[]
            {
                "virtual", "vpn", "vmware", "virtualbox", "hyper-v", "vethernet",
                "wsl", "tap adapter", "tun adapter", "loopback", "pseudo",
                "wan miniport", "parallels", "docker"
            };
            foreach (string word in skip)
                if (hay.Contains(word)) return true;
            return false;
        }

        private static string KindOf(NetworkInterfaceType type)
        {
            if (type == NetworkInterfaceType.Wwanpp || type == NetworkInterfaceType.Wwanpp2 ||
                type == NetworkInterfaceType.Wman)
                return "cellular";
            if (type == NetworkInterfaceType.Wireless80211) return "wi-fi";
            if (type == NetworkInterfaceType.Ethernet || type == NetworkInterfaceType.FastEthernetT ||
                type == NetworkInterfaceType.FastEthernetFx || type == NetworkInterfaceType.GigabitEthernet)
                return "ethernet";
            if (type == NetworkInterfaceType.Ppp || type == NetworkInterfaceType.Slip ||
                type == NetworkInterfaceType.GenericModem || type == NetworkInterfaceType.Isdn ||
                type == NetworkInterfaceType.BasicIsdn || type == NetworkInterfaceType.PrimaryIsdn)
                return "dial-up";
            return "network";
        }

        private static int RankOf(string kind)
        {
            if (kind == "cellular") return 5;
            if (kind == "wi-fi") return 4;
            if (kind == "ethernet") return 3;
            if (kind == "dial-up") return 2;
            return 1;
        }

        // Route metric is a hint, not a fact about reachability. Windows can
        // have several default routes; a lower metric normally wins. If WMI is
        // unavailable or denied, the interface type still gives a sensible order.
        private static Dictionary<string, int> RouteMetrics()
        {
            Dictionary<string, int> map = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
            try
            {
                using (System.Management.ManagementObjectSearcher searcher =
                    new System.Management.ManagementObjectSearcher(
                        "SELECT Destination, Mask, NextHop, Metric FROM Win32_IP4RouteRecord"))
                {
                    foreach (System.Management.ManagementObject o in searcher.Get())
                    {
                        string dest = o["Destination"] == null ? "" : o["Destination"].ToString();
                        string mask = o["Mask"] == null ? "" : o["Mask"].ToString();
                        string hop = o["NextHop"] == null ? "" : o["NextHop"].ToString();
                        if (dest != "0.0.0.0" || mask != "0.0.0.0" || hop.Length == 0) continue;
                        int metric;
                        try { metric = Convert.ToInt32(o["Metric"] == null ? 9999 : o["Metric"]); }
                        catch { metric = 9999; }
                        int existing;
                        if (!map.TryGetValue(hop, out existing) || metric < existing) map[hop] = metric;
                    }
                }
            }
            catch { }
            return map;
        }

        public static List<NetworkCandidate> DetectCandidates()
        {
            List<NetworkCandidate> list = new List<NetworkCandidate>();
            try
            {
                Dictionary<string, int> metrics = RouteMetrics();
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni == null || ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (IsVirtualOrVpn(ni)) continue;
                    IPInterfaceProperties props = ni.GetIPProperties();
                    if (props == null) continue;

                    string localIp = "";
                    foreach (UnicastIPAddressInformation u in props.UnicastAddresses)
                    {
                        if (u == null || u.Address == null || u.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string ip = u.Address.ToString();
                        if (ip == "0.0.0.0" || ip.StartsWith("169.254.")) continue;
                        localIp = ip;
                        break;
                    }
                    if (localIp.Length == 0) continue;

                    string gateway = "";
                    foreach (GatewayIPAddressInformation gw in props.GatewayAddresses)
                    {
                        if (gw == null || gw.Address == null || gw.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string ip = gw.Address.ToString();
                        if (ip == "0.0.0.0") continue;
                        gateway = ip;
                        break;
                    }
                    if (gateway.Length == 0)
                        foreach (IPAddress dhcp in props.DhcpServerAddresses)
                        {
                            if (dhcp == null || dhcp.AddressFamily != AddressFamily.InterNetwork) continue;
                            gateway = dhcp.ToString();
                            break;
                        }
                    if (gateway.Length == 0) continue;

                    string kind = KindOf(ni.NetworkInterfaceType);
                    int metric = 9999;
                    if (!metrics.TryGetValue(gateway, out metric)) metric = 9999;
                    list.Add(new NetworkCandidate
                    {
                        InterfaceName = ni.Name ?? "",
                        InterfaceId = ni.Id ?? "",
                        InterfaceKind = kind,
                        GatewayIp = gateway,
                        LocalIp = localIp,
                        Metric = metric,
                        TypeRank = RankOf(kind)
                    });
                }
                list.Sort(delegate(NetworkCandidate a, NetworkCandidate b)
                {
                    int c = b.TypeRank.CompareTo(a.TypeRank);
                    if (c != 0) return c;
                    c = a.Metric.CompareTo(b.Metric);
                    if (c != 0) return c;
                    return string.Compare(a.InterfaceName, b.InterfaceName, StringComparison.OrdinalIgnoreCase);
                });
            }
            catch { }
            return list;
        }

        public static NetworkCandidate BestGateway()
        {
            List<NetworkCandidate> all = DetectCandidates();
            return all.Count == 0 ? null : all[0];
        }

        public static NetworkCandidate FindByGateway(string gatewayIp)
        {
            if (string.IsNullOrEmpty(gatewayIp)) return null;
            foreach (NetworkCandidate c in DetectCandidates())
                if (string.Equals(c.GatewayIp, gatewayIp.Trim(), StringComparison.OrdinalIgnoreCase)) return c;
            return null;
        }

        // Raw IPv4, raw host:port, http:// and https:// all become a usable
        // web-API base address. No proprietary router path is assumed.
        public static string NormalizeGateway(string gatewayOrUrl)
        {
            string s = gatewayOrUrl == null ? "" : gatewayOrUrl.Trim();
            if (s.Length == 0) return "";
            try
            {
                if (!s.Contains("://")) s = "http://" + s;
                Uri u = new Uri(s);
                if (u.HostNameType != UriHostNameType.IPv4 && u.HostNameType != UriHostNameType.Dns) return "";
                return u.GetLeftPart(UriPartial.Authority);
            }
            catch { return ""; }
        }

        public static string AutoGatewayUrl()
        {
            NetworkCandidate best = BestGateway();
            return best == null ? "" : NormalizeGateway(best.GatewayIp);
        }

        public static string Describe()
        {
            StringBuilder sb = new StringBuilder();
            sb.Append("host=" + HostName());
            List<NetworkCandidate> all = DetectCandidates();
            if (all.Count == 0)
            {
                sb.Append("; no active IPv4 gateway detected");
                return sb.ToString();
            }
            for (int i = 0; i < all.Count && i < 4; i++)
            {
                sb.Append("; ");
                sb.Append(i == 0 ? "best=" : "also=");
                sb.Append(all[i].Display);
            }
            if (all.Count > 4) sb.Append("; +" + (all.Count - 4) + " more");
            return sb.ToString();
        }
    }

    // Loopback transport for tests and for same-machine peers: frames written
    // with Send() appear on the peer's Frame event, in-process. It lets the
    // routing rules be verified without hardware or a network.
    public sealed class LoopTransport : ITransport
    {
        public event Action<string, byte[]> Frame;

        private readonly string _name;
        private readonly int _maxFrame;
        private readonly int _bitRate;
        private readonly List<string> _tx = new List<string>();
        private readonly bool _needsConsent;
        private static readonly object _meshLock = new object();
        private static readonly Dictionary<string, LoopTransport> _Peers = new Dictionary<string, LoopTransport>();
        private string _bindAs;

        public LoopTransport(string name, int maxFrameBytes, int bitRate)
            : this(name, maxFrameBytes, bitRate, false)
        {
        }

        public LoopTransport(string name, int maxFrameBytes, int bitRate, bool requiresConsent)
        {
            _name = name;
            _maxFrame = maxFrameBytes;
            _bitRate = bitRate;
            _needsConsent = requiresConsent;
        }

        public string Name { get { return _name; } }
        public int MaxFrameBytes { get { return _maxFrame; } }
        public int BitRate { get { return _bitRate; } }
        public bool RequiresConsent { get { return _needsConsent; } }
        public bool Ready { get { return true; } }
        public string LastError { get { return ""; } }
        public List<string> Transmitted { get { return _tx; } }

        public void Bind(string id)
        {
            lock (_meshLock) { _Peers[id] = this; }
            _bindAs = id;
        }

        public static void Reset()
        {
            lock (_meshLock) { _Peers.Clear(); }
        }

        public bool Send(string to, byte[] frame)
        {
            LoopTransport peer;
            lock (_meshLock) _Peers.TryGetValue(to, out peer);
            if (peer == null) return false;
            _tx.Add(to + "|" + Encoding.UTF8.GetString(frame));
            peer.Raise(_bindAs, frame);
            return true;
        }

        private void Raise(string from, byte[] frame)
        {
            Action<string, byte[]> h = Frame;
            if (h != null) h(from, frame);
        }
    }

    // =====================================================================
    // Shared-folder ("sneakernet") transport. ADDITIVE and inert until the
    // user points it at a folder: no folder, no thread, nothing written.
    //
    // It carries exactly ONE thing - already-sealed offline mail
    // (OfflineSeal.Verb = "ECHATK"). That is the only line whose authenticity
    // the receiver can check from its own key book with no live channel:
    //   * the box is sealed to the receiver's identity key, and
    //   * the line is signed by the sender's identity key, verified in
    //     OfflineSeal.OpenWith before a byte is decrypted.
    // It NEVER writes a live ECHAT / KEYX / INVITE, and it NEVER accepts one
    // from the folder: a shared folder is writable by anyone who can reach it,
    // so trusting a dropped "INVITE" or "KEYX" there would let a file drop
    // forge a call or inject a session key. Only ECHATK crosses this seam.
    //
    // Honest limits (say them, do not paper over):
    //   * store-and-forward: latency is however often the two people share the
    //     medium, not seconds;
    //   * whoever can read the folder sees metadata - that two numbers
    //     exchanged something, when, and how big - even though the content is
    //     sealed. Put it on media you would hand over by choice;
    //   * both sides must already know each other's identity key (a previous
    //     chat, or the relay directory) - a first contact cannot be sealed
    //     with no network at all;
    //   * anyone with write access can withhold or replay files (DoS); content
    //     cannot be forged, and a per-device seen-index stops re-delivery.
    //
    // Not registered in TransportRouter on purpose: the router treats "cannot
    // take this frame" as a failure and cools the link down, which would make
    // every non-sealed line (KEYX, INVITE, ECHAT) look like a broken folder.
    // LineOut() calls it explicitly, and only after every live path refused.
    // =====================================================================
    public sealed class DropTransport : ITransport
    {
        public event Action<string, byte[]> Frame;

        private readonly string _folder;
        private readonly string _me;
        private readonly string _statePath;
        private readonly HashSet<string> _seen = new HashSet<string>();
        private readonly object _lock = new object();
        private Thread _thread;
        private volatile bool _run;
        private string _error = "";
        private long _delivered;

        public const string Suffix = ".sealed";
        public const string Magic = "SNEAK|1";
        public const int MaxFrame = 64 * 1024;
        private const int PollMs = 3000;

        public DropTransport(string folder, string myNumber, string statePath)
        {
            _folder = (folder ?? "").Trim();
            _me = (myNumber ?? "").Trim();
            _statePath = statePath ?? "";
            try
            {
                if (_statePath.Length > 0 && File.Exists(_statePath))
                    foreach (string ln in File.ReadAllLines(_statePath))
                        if (ln != null && ln.Length > 0) _seen.Add(ln);
            }
            catch { }
        }

        public string Name { get { return "sneakernet"; } }
        public int MaxFrameBytes { get { return MaxFrame; } }
        public int BitRate { get { return 0; } }             // unknown; not a media link
        public bool RequiresConsent { get { return false; } } // your own mail only
        public bool Ready { get { return _run && _folder.Length > 0 && Directory.Exists(_folder); } }
        public string LastError { get { return _error; } }
        public long Delivered { get { return Interlocked.Read(ref _delivered); } }
        public string Folder { get { return _folder; } }

        public bool Start()
        {
            if (_folder.Length == 0) { _error = "no folder configured"; return false; }
            if (_run) return true;
            try { Directory.CreateDirectory(_folder); }
            catch (Exception ex) { _error = "cannot use folder: " + ex.Message; return false; }
            _run = true;
            _thread = new Thread(Loop);
            _thread.IsBackground = true;
            _thread.Name = "Sneakernet";
            _thread.Start();
            return true;
        }

        public void Stop()
        {
            _run = false;
            try { if (_thread != null) _thread.Join(2000); } catch { }
            _thread = null;
        }

        // Only already-sealed mail is written. Anything else returns false so
        // LineOut() reports "not delivered" and the caller keeps its existing
        // behaviour (the line was never safe for a shared folder anyway).
        public bool Send(string to, byte[] frame)
        {
            try
            {
                if (!_run || frame == null || frame.Length == 0) return false;
                if (_me.Length == 0) { _error = "no own number"; return false; }
                string s = Encoding.UTF8.GetString(frame);
                if (!s.StartsWith(OfflineSeal.Verb + "|", StringComparison.Ordinal))
                { _error = "only sealed mail may use a shared folder"; return false; }
                if (frame.Length > MaxFrame) { _error = "sealed line too large"; return false; }
                string to2 = Sanitize(to);
                if (to2.Length == 0) { _error = "no recipient"; return false; }

                string name = to2 + "__" + Guid.NewGuid().ToString("N") + Suffix;
                string final = Path.Combine(_folder, name);
                string tmp = final + ".tmp";
                string body = Magic + "|" + Sanitize(_me) + "|" + to2 + "\n" + s;
                File.WriteAllBytes(tmp, Encoding.UTF8.GetBytes(body));
                // Atomic publish: a reader never sees a half-written envelope.
                File.Move(tmp, final);
                _error = "";
                return true;
            }
            catch (Exception ex) { _error = ex.Message; return false; }
        }

        private void Loop()
        {
            while (_run)
            {
                try { ScanOnce(); }
                catch (Exception ex) { _error = ex.Message; }
                try { Thread.Sleep(PollMs); } catch { }
            }
        }

        private void ScanOnce()
        {
            if (!Directory.Exists(_folder)) return;
            string[] files;
            try { files = Directory.GetFiles(_folder, "*" + Suffix); }
            catch { return; }
            for (int i = 0; i < files.Length; i++)
            {
                string f = files[i];
                string name = Path.GetFileName(f);
                lock (_lock) { if (_seen.Contains(name)) continue; }

                byte[] raw;
                try { raw = File.ReadAllBytes(f); }
                catch { continue; }                 // a writer may still hold it
                string text = Encoding.UTF8.GetString(raw);
                int nl = text.IndexOf('\n');
                if (nl < 0) { MarkSeen(name); continue; }
                string head = text.Substring(0, nl).Trim();
                string line = text.Substring(nl + 1).Trim();
                string[] h = head.Split('|');
                if (h.Length < 4 || h[0] != "SNEAK" || h[1] != "1") { MarkSeen(name); continue; }
                string from = h[2];
                string to = h[3];
                // Not ours: leave it for the intended recipient without marking
                // seen (a different profile on the same folder must still get it).
                if (to != _me) continue;
                // Our own write, or an empty sender: nothing to deliver.
                if (from.Length == 0 || from == _me) { MarkSeen(name); continue; }
                // Refuse anything that is not a sealed envelope. This is the
                // gate that stops a dropped file from injecting signalling.
                if (!line.StartsWith(OfflineSeal.Verb + "|", StringComparison.Ordinal))
                { MarkSeen(name); continue; }

                // Mark BEFORE delivering: at-most-once across a crash. A line
                // held for a missing key is queued by HandleOfflineEchat, so
                // marking early cannot lose it.
                MarkSeen(name);
                Interlocked.Increment(ref _delivered);
                Action<string, byte[]> h2 = Frame;
                if (h2 != null) h2(from, Encoding.UTF8.GetBytes(line));
            }
        }

        private void MarkSeen(string name)
        {
            lock (_lock)
            {
                if (!_seen.Add(name)) return;
                try
                {
                    if (_statePath.Length > 0)
                    {
                        string dir = Path.GetDirectoryName(_statePath);
                        if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                        File.AppendAllText(_statePath, name + "\n", Encoding.UTF8);
                    }
                }
                catch { }
            }
        }

        private static string Sanitize(string s)
        {
            if (string.IsNullOrEmpty(s)) return "";
            StringBuilder b = new StringBuilder(s.Length);
            for (int i = 0; i < s.Length && b.Length < 40; i++)
            {
                char c = s[i];
                if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') ||
                    (c >= 'a' && c <= 'z') || c == '-' || c == '_') b.Append(c);
            }
            return b.ToString();
        }
    }

    // One line of the route table, in the words the settings page shows. The
    // display strings come from the same fields the router judged, so what a
    // person reads is what the code did - not a description written afterwards.
    public sealed class RouteRow
    {
        public string Name = "";
        public bool IsReady;
        public int FrameLimit;            // 0 = no ceiling declared
        public int Rate;                  // bits/sec, 0 = unknown
        public bool NeedsConsent;
        public bool ConsentGranted;

        public string Link { get { return Name; } }
        public string Ready { get { return IsReady ? "ready" : "down"; } }
        public string MaxFrame { get { return FrameLimit == 0 ? "any size" : FrameLimit + " B"; } }
        public string BitRate
        {
            get
            {
                if (Rate == 0) return "unknown";
                if (Rate >= 1000) return (Rate / 1000) + " kbps";
                return Rate + " bps";
            }
        }
        public string Consent
        {
            get
            {
                if (!NeedsConsent) return "own traffic only";
                return ConsentGranted ? "carries for peers" : "refused";
            }
        }
    }

    // Route chooser. Selection is deterministic and explainable, because the
    // UI has to tell the user which way a message actually went.
    public sealed class TransportRouter
    {
        private readonly List<ITransport> _transports = new List<ITransport>();
        private readonly Dictionary<string, bool> _consent = new Dictionary<string, bool>();
        private readonly object _lock = new object();

        // What a link that carries for other people does when the user has not
        // been asked about that particular link yet. False is the honest default:
        // "your node will not relay strangers until you say so". The settings
        // page turns it on once, explicitly, and it then covers links that get
        // registered later (a radio adapter plugged in tomorrow).
        public bool DefaultConsentGranted = false;

        public event Action<string, string> RouteNotice;   // transport name, detail

        public void Add(ITransport t)
        {
            if (t == null) return;
            lock (_lock) _transports.Add(t);
        }

        public void SetConsent(string transportName, bool allowed)
        {
            lock (_lock) _consent[transportName] = allowed;
        }

        public bool ConsentFor(string transportName)
        {
            lock (_lock)
            {
                bool v;
                if (_consent.TryGetValue(transportName ?? "", out v)) return v;
                return DefaultConsentGranted;
            }
        }

        public List<RouteRow> Rows()
        {
            List<RouteRow> rows = new List<RouteRow>();
            lock (_lock)
            {
                foreach (ITransport t in _transports)
                {
                    RouteRow r = new RouteRow();
                    r.Name = t.Name;
                    r.IsReady = t.Ready;
                    r.FrameLimit = t.MaxFrameBytes;
                    r.Rate = t.BitRate;
                    r.NeedsConsent = t.RequiresConsent;
                    r.ConsentGranted = ConsentForLocked(t.Name);
                    rows.Add(r);
                }
            }
            return rows;
        }

        public List<string> ConsentLinks()
        {
            List<string> names = new List<string>();
            lock (_lock)
            {
                foreach (ITransport t in _transports)
                    if (t.RequiresConsent) names.Add(t.Name);
            }
            return names;
        }

        private bool ConsentForLocked(string transportName)
        {
            bool v;
            if (_consent.TryGetValue(transportName ?? "", out v)) return v;
            return DefaultConsentGranted;
        }

        // The one-line summary the logs and the selftest read. Derived from Rows()
        // so the table on screen and the router's own decision can never disagree.
        public List<string> Describe()
        {
            List<string> rows = new List<string>();
            foreach (RouteRow r in Rows())
                rows.Add(r.Name + " ready=" + (r.IsReady ? "yes" : "no") +
                         " maxFrame=" + (r.FrameLimit == 0 ? "any" : r.FrameLimit.ToString()) +
                         " bitrate=" + (r.Rate == 0 ? "any" : r.Rate.ToString()) +
                         (r.NeedsConsent ? " consent=" + (r.ConsentGranted ? "granted" : "withheld") : ""));
            return rows;
        }

        // A radio link at these rates cannot carry voice; keep the number in one
        // place so the ceiling is a policy, not a comment.
        public const int MIN_MEDIA_BITRATE = 64000;

        public ITransport Pick(int frameBytes, PayloadClass kind, out string why)
        {
            ITransport best = null;
            int bestScore = int.MinValue;
            string lastReject = "no transport registered";
            lock (_lock)
            {
                foreach (ITransport t in _transports)
                {
                    string reject = Reject(t, frameBytes, kind);
                    if (reject != null) { lastReject = t.Name + " " + reject; continue; }
                    // Order of preference: a link we own (lan / mesh / radio) beats
                    // the relay, because the relay is a third-party hop and removing
                    // those is the point of this app. The relay still wins whenever it
                    // is the only route that can carry the frame, and LineOut() falls
                    // back to the relay socket if a direct link refuses the send, so
                    // this ordering cannot cost delivery.
                    int score = (t.Ready ? 100 : 0) + (t.Name == "relay" ? 0 : 25);
                    if (score > bestScore) { bestScore = score; best = t; }
                }
            }
            why = best != null ? "selected" : lastReject;
            if (best == null && kind == PayloadClass.Media)
                Notice("none", "media has no route - every available link is too narrow or too small for " + frameBytes + " bytes");
            return best;
        }

        private string Reject(ITransport t, int frameBytes, PayloadClass kind)
        {
            if (!t.Ready) return "not ready";
            if (t.MaxFrameBytes > 0 && frameBytes > t.MaxFrameBytes) return "frame too large";
            if (kind == PayloadClass.Media && t.BitRate > 0 && t.BitRate < MIN_MEDIA_BITRATE) return "link too slow for media";
            if (t.RequiresConsent && !ConsentForLocked(t.Name)) return "consent withheld";
            return null;
        }

        // Smart automatic failover. Try candidates in order; a transport that
        // is not ready, too small/slow, without consent, cooling down after a
        // recent failure, or whose Send returns false is skipped and the next
        // is tried. Nothing changes for callers that just want "did anyone
        // take it". `via` names the winner, or the last failure.
        public bool TrySend(string to, byte[] frame, PayloadClass kind, out string via)
        {
            List<ITransport> ordered = Candidates(frame.Length, kind, false);
            // first pass skips cooldowns; second pass, if nothing took it,
            // retries even cooldowns as a last resort.
            for (int pass = 0; pass < 2; pass++)
            {
                bool includeCooled = pass == 1;
                List<ITransport> list = ordered;
                if (includeCooled)
                {
                    list = new List<ITransport>(ordered);
                    // also reconsider transports rejected for cooldown
                    lock (_lock)
                    {
                        foreach (ITransport t in _transports)
                        {
                            if (RejectBasic(t, frame.Length, kind) != null) continue;
                            if (!list.Contains(t) && InCooldownLocked(t.Name)) list.Add(t);
                        }
                    }
                }
                for (int i = 0; i < list.Count; i++)
                {
                    ITransport t = list[i];
                    bool ok = false;
                    try { ok = t.Send(to, frame); } catch { ok = false; }
                    if (ok)
                    {
                        MarkOk(t.Name);
                        via = t.Name;
                        Notice(t.Name, "delivered " + frame.Length + "B to " + to + " over " + t.Name);
                        return true;
                    }
                    MarkFailed(t.Name);
                }
            }
            via = "none (no transport accepted the frame)";
            if (kind == PayloadClass.Media)
                Notice("none", "media has no route - every available link is too narrow or too small for " + frame.Length + " bytes");
            return false;
        }

        // Ordered list of transports that could carry this frame right now.
        public List<ITransport> Candidates(int frameBytes, PayloadClass kind, bool includeCooldown)
        {
            List<ITransport> list = new List<ITransport>();
            lock (_lock)
            {
                // simple stable sort: collect then order by score
                List<KeyValuePair<int, ITransport>> scored = new List<KeyValuePair<int, ITransport>>();
                foreach (ITransport t in _transports)
                {
                    string reject = Reject(t, frameBytes, kind);
                    if (reject != null) continue;
                    if (!includeCooldown && InCooldownLocked(t.Name)) continue;
                    int score = (t.Ready ? 100 : 0) + (t.Name == "relay" ? 0 : 25);
                    scored.Add(new KeyValuePair<int, ITransport>(score, t));
                }
                scored.Sort(delegate(KeyValuePair<int, ITransport> a, KeyValuePair<int, ITransport> b)
                {
                    return b.Key.CompareTo(a.Key);   // descending
                });
                for (int i = 0; i < scored.Count; i++) list.Add(scored[i].Value);
            }
            return list;
        }

        // ── health: cooldown a transport briefly after it refuses a send ──
        public int FailureCooldownSeconds = 3;
        private readonly Dictionary<string, DateTime> _cooldown = new Dictionary<string, DateTime>();
        private readonly Dictionary<string, int> _failures = new Dictionary<string, int>();

        public int FailureCount(string name)
        {
            int n; lock (_lock) { if (_failures.TryGetValue(name ?? "", out n)) return n; return 0; }
        }

        private bool InCooldownLocked(string name)
        {
            DateTime until;
            if (_cooldown.TryGetValue(name ?? "", out until)) return DateTime.UtcNow < until;
            return false;
        }

        private void MarkFailed(string name)
        {
            lock (_lock)
            {
                int n; if (_failures.TryGetValue(name, out n)) n++; else n = 1;
                _failures[name] = n;
                _cooldown[name] = DateTime.UtcNow.AddSeconds(FailureCooldownSeconds);
            }
            Notice(name, "send failed; cooling down " + FailureCooldownSeconds + "s, switching to next transport");
        }

        private void MarkOk(string name)
        {
            lock (_lock) { _cooldown.Remove(name); }
        }

        // Reject checks without the cooldown clause (for reconsidering).
        private string RejectBasic(ITransport t, int frameBytes, PayloadClass kind)
        {
            if (!t.Ready) return "not ready";
            if (t.MaxFrameBytes > 0 && frameBytes > t.MaxFrameBytes) return "frame too large";
            if (kind == PayloadClass.Media && t.BitRate > 0 && t.BitRate < MIN_MEDIA_BITRATE) return "link too slow for media";
            if (t.RequiresConsent && !ConsentForLocked(t.Name)) return "consent withheld";
            return null;
        }

        private void Notice(string name, string detail)
        {
            Action<string, string> h = RouteNotice;
            if (h != null) h(name, detail);
        }

        // Convenience for text-sized payloads: tells the caller whether the line
        // could ever fit a radio link, which is how "sent over radio, text only"
        // becomes a fact the UI can assert instead of a hope.
        public bool RadioCanCarry(int frameBytes, PayloadClass kind)
        {
            lock (_lock)
            {
                foreach (ITransport t in _transports)
                {
                    if (t.Name == "relay") continue;
                    if (Reject(t, frameBytes, kind) == null) return true;
                }
            }
            return false;
        }
    }
}
