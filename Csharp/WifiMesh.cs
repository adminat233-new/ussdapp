using System;
using System.Collections.Generic;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;

namespace UssdApp
{
    // =====================================================================
    // WifiMesh - WiFi-mode multi-hop mesh. ADDITIVE, opt-in (wifi_mode +
    // wifi_mesh). Nothing here runs on cellular, and CallRouter is untouched.
    //
    // The ask, honestly built on what TNSRL already does:
    //   * Every connected device can be a relay and a hop. TNSRL discovers
    //     peers on the LAN (and gossips routes up to 3 hops); a mesh hop is
    //     one of those peers. We add nothing to discovery beyond a
    //     self-describing `pub=` field so a peer can seal a layer to it.
    //   * "Every packet is encrypted and only decrypts when it reaches its
    //     destined device." Signalling/chat inner lines are sealed in Onion
    //     layers (Security.Onion): each hop opens ONLY its own layer, which
    //     names ONLY the next hop. A hop cannot read the payload, the
    //     sender, or the destination of the inner payload. Call MEDIA is
    //     already AES-CTR encrypted with a per-call DH key before it gets
    //     here; we forward the ciphertext opaquely - no hop holds the key.
    //   * Calls, too. When mesh is on and a route to the number exists,
    //     call signalling (INVITE/ACCEPT/CONFIRM/BYE/DTMF...) rides mesh
    //     hops, and media rides mesh hops. Falls back to direct + relay.
    //
    // What is NOT claimed (honest boundary):
    //   * A hop still sees packet size and timing, and which endpoint hands
    //     it what (route header). Onion layers hide pairing, not volume.
    //   * `pub=` in TNSRL announcements is UNVERIFIED today (the TNSRL
    //     signature is advisory; AGENTS L12 / ROADMAP onion-TOFU). A
    //     hostile peer can advertise a key; it cannot read others' layers,
    //     but trust in a hop key is first-use, not directory-verified.
    //   * `RM` media is never onion-layered; media is opaque ciphertext.
    //   * Same-network chat still needs a route; offline devices get mail
    //     only via a relay if one exists.
    //   * Max layers = Security.Onion.MaxLayers (4); intermediates capped.
    //
    // Wire:
    //   signalling: WMH|<onion token>          on UDP MeshPort
    //   media:      WMM|<id,id,...>|<b64(ciphertext)>  on UDP MeshPort
    //   inner (inside onion END, only destination opens):
    //               WFM|<from>|<to>|<kind>|<b64(payload)>
    //
    // C# 5 / .NET 4.0 BCL only. ASCII source.
    // =====================================================================

    public sealed class WifiMeshHop
    {
        public string Id = "";       // fingerprint of Pub
        public string Number = "";   // app number, if known
        public string Pub = "";      // identity public key, base64
        public string Ip = "";       // reachable address
        public int Port = WifiMesh.MeshPort;
        public int Hops;             // gossip hop count (0 = direct neighbour)
        public DateTime SeenUtc;

        public IPEndPoint Endpoint
        {
            get
            {
                IPAddress a;
                if (!IPAddress.TryParse(Ip, out a)) return null;
                return new IPEndPoint(a, Port > 0 ? Port : WifiMesh.MeshPort);
            }
        }
    }

    public static class WifiMesh
    {
        public const int MeshPort = 45676;
        public const int MaxHops = 3;
        public const int MaxFrameBytes = 32768;
        public const string SigVerb = "WMH|";
        public const string MediaVerb = "WMM|";
        public const string InnerVerb = "WFM|";

        public static string Sanitize(string s, int max)
        {
            if (string.IsNullOrEmpty(s)) return "";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < s.Length && b.Length < max; i++)
            {
                char ch = s[i];
                if (ch == '|' || ch < ' ' || ch == ' ') continue;
                b.Append(ch);
            }
            return b.ToString();
        }

        // Hop-key pinning rule. A route may be used as a hop only if its
        // advertised key matches the one we have pinned for that number. No pin
        // yet (first sight) is allowed - that is TOFU, and the honest limit - but
        // a DIFFERENT key for a number we already know is refused outright.
        // Kept pure so the suite can prove the rule without a live node.
        public static bool HopKeyAllowed(string pinned, string advertised)
        {
            if (string.IsNullOrEmpty(advertised)) return false;
            if (string.IsNullOrEmpty(pinned)) return true;
            return pinned == advertised;
        }

        // Build a WifiMeshHop from a TNSRL route. A route without a usable
        // public key or address is NOT a mesh hop (cannot seal a layer to it).
        public static WifiMeshHop FromRoute(TnsrlRoute r)
        {
            if (r == null) return null;
            string pub = (r.PublicKeyB64 ?? "").Trim();
            if (pub.Length == 0) return null;
            if (r.Address == null) return null;
            string ip = r.Address.ToString();
            if (string.IsNullOrEmpty(ip)) return null;
            WifiMeshHop h = new WifiMeshHop();
            h.Pub = pub;
            h.Ip = ip;
            // The route's own mesh port when it advertised one; otherwise the
            // default. This is what lets three processes on one PC (or a node
            // behind a forward) actually reach each other instead of all
            // binding the same UDP port.
            h.Port = r.MeshPort > 0 ? r.MeshPort : WifiMesh.MeshPort;
            h.Number = Sanitize(r.Number, 24);
            h.Hops = r.HopCount;
            h.SeenUtc = r.LastSeenUtc;
            try { h.Id = Identity.FingerprintOf(pub); } catch { h.Id = ""; }
            if (string.IsNullOrEmpty(h.Id)) return null;
            return h;
        }

        // Deterministic, loop-free path. We have a flat gossip table, not a
        // full graph, so we cannot BFS arbitrary multi-hop; honest: pick up
        // to 2 freshest lowest-hop intermediates that are NOT us and NOT the
        // target. Total layers = 1(self) + intermediates + 1(target) <= 4.
        public static int SelectPath(IList<WifiMeshHop> all, string myId,
                                     string targetId, out List<WifiMeshHop> path,
                                     out string why)
        {
            path = new List<WifiMeshHop>();
            why = "";
            if (all == null || all.Count == 0) { why = "no peers"; return 0; }
            if (string.IsNullOrEmpty(targetId)) { why = "no target key"; return 0; }

            List<WifiMeshHop> pool = new List<WifiMeshHop>();
            HashSet<string> seen = new HashSet<string>();
            foreach (WifiMeshHop h in all)
            {
                if (h == null) continue;
                if (string.IsNullOrEmpty(h.Id) || string.IsNullOrEmpty(h.Pub) || string.IsNullOrEmpty(h.Ip)) continue;
                if (h.Id == myId) continue;            // never hop to ourselves
                if (h.Id == targetId) continue;        // target is handled separately
                if (h.Hops > MaxHops) continue;
                if (!seen.Add(h.Id)) continue;         // no loops / duplicates
                pool.Add(h);
            }
            // freshest, then fewest hops
            pool.Sort(delegate(WifiMeshHop a, WifiMeshHop b)
            {
                int c = a.Hops.CompareTo(b.Hops);
                if (c != 0) return c;
                return b.SeenUtc.CompareTo(a.SeenUtc);
            });

            int budget = Onion.MaxLayers - 2;          // room for self + target
            if (budget > MaxHops) budget = MaxHops;
            for (int i = 0; i < pool.Count && path.Count < budget; i++)
                path.Add(pool[i]);
            return path.Count;
        }

        // Find a hop by app number (for calls) or by id.
        public static WifiMeshHop FindTarget(IList<WifiMeshHop> all, string myId,
                                             string numberOrId)
        {
            if (all == null) return null;
            WifiMeshHop byId = null;
            WifiMeshHop byNum = null;
            foreach (WifiMeshHop h in all)
            {
                if (h == null) continue;
                if (h.Id == myId) continue;
                if (string.IsNullOrEmpty(h.Pub) || string.IsNullOrEmpty(h.Ip)) continue;
                if (h.Id == numberOrId && byId == null) byId = h;
                if (!string.IsNullOrEmpty(h.Number) && h.Number == numberOrId && byNum == null) byNum = h;
            }
            return byId ?? byNum;
        }

        // Inner line delivered only to the destination. Payload is base64 so
        // it cannot inject a pipe or forge a field.
        public static string BuildInner(string from, string to, string kind, string payload)
        {
            return InnerVerb +
                   Sanitize(from, 40) + "|" + Sanitize(to, 40) + "|" +
                   Sanitize(kind, 16) + "|" +
                   Convert.ToBase64String(Encoding.UTF8.GetBytes(payload ?? ""));
        }

        public static bool TryParseInner(string inner, out string from,
                                         out string to, out string kind, out string payload)
        {
            from = ""; to = ""; kind = ""; payload = "";
            if (string.IsNullOrEmpty(inner) || !inner.StartsWith(InnerVerb, StringComparison.Ordinal))
                return false;
            string[] p = inner.Split(new char[] { '|' }, 5);
            if (p.Length != 5) return false;
            from = p[1]; to = p[2]; kind = p[3];
            try { payload = Encoding.UTF8.GetString(Convert.FromBase64String(p[4])); }
            catch { payload = ""; return false; }
            return true;
        }

        // Build a layered envelope. We are hop 0; we peel our own layer here
        // and hand back what to send to `firstId`. target* are the DESTINATION
        // (pub + fingerprint), which is NOT us and NOT in `hops`.
        public static string BuildEnvelope(Identity me, IList<WifiMeshHop> hops,
                                           string targetPub, string targetId,
                                           string inner, out string firstId, out string token,
                                           out string why)
        {
            firstId = ""; token = ""; why = "";
            if (me == null) { why = "no identity"; return null; }
            if (string.IsNullOrEmpty(targetPub) || string.IsNullOrEmpty(targetId)) { why = "no target key"; return null; }

            List<WifiMeshHop> mid = new List<WifiMeshHop>();
            if (hops != null)
                foreach (WifiMeshHop h in hops)
                {
                    if (h == null) continue;
                    if (h.Id == targetId || h.Id == me.Fingerprint) continue;
                    if (mid.Count >= Onion.MaxLayers - 2) break;
                    mid.Add(h);
                }

            List<string> pubs = new List<string>();
            List<string> nexts = new List<string>();
            pubs.Add(me.PublicBase64);
            if (mid.Count == 0)
            {
                nexts.Add(targetId);                    // my layer -> destination
            }
            else
            {
                nexts.Add(mid[0].Id);                   // my layer -> first hop
                for (int i = 0; i < mid.Count; i++)
                {
                    pubs.Add(mid[i].Pub);
                    nexts.Add(i + 1 < mid.Count ? mid[i + 1].Id : targetId);
                }
            }
            pubs.Add(targetPub);
            nexts.Add("");                              // last hop -> END (no rewrap)

            if (pubs.Count > Onion.MaxLayers) { why = "too many layers"; return null; }

            string full = Onion.Build(pubs, nexts, targetId, inner);
            if (string.IsNullOrEmpty(full)) { why = "onion build failed"; return null; }

            OnionHop mine = Onion.Peel(me, full);
            if (mine == null || mine.Kind != "HOP" || string.IsNullOrEmpty(mine.Body)) { why = "self-peel failed"; return null; }
            firstId = mine.Dest;
            token = mine.Body;
            return token;
        }

        // Media envelope: ids (intermediates + destination) then opaque
        // ciphertext. Each hop consumes its id; last id -> deliver.
        public static string BuildMedia(IList<string> ids, byte[] pkt)
        {
            if (pkt == null) return null;
            StringBuilder sb = new StringBuilder(MediaVerb);
            if (ids != null)
                for (int i = 0; i < ids.Count; i++)
                {
                    if (i > 0) sb.Append(',');
                    sb.Append(Sanitize(ids[i], 64));
                }
            sb.Append('|').Append(Convert.ToBase64String(pkt));
            if (sb.Length > MaxFrameBytes * 4) return null;
            return sb.ToString();
        }

        public static bool TryParseMedia(string line, out string idsCsv, out byte[] pkt)
        {
            idsCsv = ""; pkt = null;
            if (string.IsNullOrEmpty(line) || !line.StartsWith(MediaVerb, StringComparison.Ordinal))
                return false;
            string rest = line.Substring(MediaVerb.Length);
            int bar = rest.IndexOf('|');
            if (bar < 0) return false;
            idsCsv = rest.Substring(0, bar);
            try { pkt = Convert.FromBase64String(rest.Substring(bar + 1)); }
            catch { pkt = null; return false; }
            return pkt != null;
        }

        public static List<string> SplitIds(string csv)
        {
            List<string> ids = new List<string>();
            if (string.IsNullOrEmpty(csv)) return ids;
            foreach (string s in csv.Split(','))
            {
                string t = s.Trim();
                if (t.Length > 0) ids.Add(t);
            }
            return ids;
        }

        public static bool IsSignalFrame(string s)
        {
            return s != null && s.StartsWith(SigVerb, StringComparison.Ordinal);
        }
        public static bool IsMediaFrame(string s)
        {
            return s != null && s.StartsWith(MediaVerb, StringComparison.Ordinal);
        }
    }

    // Owns the UDP socket, forwards, and endpoints. Opt-in; inert otherwise.
    public sealed class WifiMeshNode
    {
        private readonly Identity _me;
        private readonly Func<IList<WifiMeshHop>> _routes;   // fresh snapshot each call
        private readonly Action<string> _log;
        private readonly object _lock = new object();

        private UdpClient _udp;
        private Thread _thread;
        private volatile bool _run;
        private volatile bool _enabled;
        private int _forwarded;
        private int _delivered;
        private int _mediaForwarded;
        private int _refused;

        // Frame(fromNumber, innerPayload): destination-only, payload already decoded.
        public event Action<string, string> Frame;
        // MediaFrame(ciphertext datagram): opaque, only destination can decrypt.
        public event Action<byte[]> MediaFrame;

        public WifiMeshNode(Identity me, Func<IList<WifiMeshHop>> routes, Action<string> log)
        {
            _me = me;
            _routes = routes;
            _log = log;
        }

        public string MyId { get { return _me == null ? "" : _me.Fingerprint; } }
        public bool Enabled { get { return _enabled; } }
        public bool Ready { get { return _enabled && _udp != null && _me != null; } }
        public int Forwarded { get { return _forwarded; } }
        public int Delivered { get { return _delivered; } }
        public int MediaForwarded { get { return _mediaForwarded; } }
        public int Refused { get { return _refused; } }
        public int PeerCount
        {
            get
            {
                List<WifiMeshHop> h = Snapshot();
                int n = 0;
                for (int i = 0; i < h.Count; i++) if (h[i].Id != MyId) n++;
                return n;
            }
        }

        public void Start(int port)
        {
            lock (_lock)
            {
                if (_thread != null) return;
                try
                {
                    _udp = new UdpClient();
                    _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                    _udp.Client.Bind(new IPEndPoint(IPAddress.Any, port));
                }
                catch
                {
                    try { _udp = new UdpClient(port); }
                    catch (Exception ex) { _udp = null; Say("mesh: cannot bind UDP " + port + ": " + ex.Message); return; }
                }
                _run = true;
                _thread = new Thread(Loop);
                _thread.IsBackground = true;
                _thread.Name = "WifiMesh";
                _thread.Start();
            }
        }

        public void Stop()
        {
            _run = false;
            try { if (_udp != null) _udp.Close(); } catch { }
            _udp = null;
        }

        public void SetEnabled(bool on)
        {
            _enabled = on;
            Say("mesh hop " + (on ? "ON" : "off") + "; " + PeerCount + " peer(s) usable");
        }

        private void Say(string s) { Action<string> l = _log; if (l != null) l(s); }

        public List<WifiMeshHop> Snapshot()
        {
            List<WifiMeshHop> hops = new List<WifiMeshHop>();
            Func<IList<WifiMeshHop>> p = _routes;
            if (p == null) return hops;
            try { IList<WifiMeshHop> got = p(); if (got != null) hops.AddRange(got); } catch { }
            return hops;
        }

        public WifiMeshHop FindByNumber(string number)
        {
            return WifiMesh.FindTarget(Snapshot(), MyId, number);
        }

        public bool HasRoute(string number)
        {
            return FindByNumber(number) != null;
        }

        public bool Send(string number, string wire)
        {
            if (!Ready || string.IsNullOrEmpty(number) || wire == null) return false;
            if (wire.Length > WifiMesh.MaxFrameBytes) return false;

            List<WifiMeshHop> all = Snapshot();
            WifiMeshHop target = WifiMesh.FindTarget(all, MyId, number);
            if (target == null) return false;

            List<WifiMeshHop> path;
            string why;
            WifiMesh.SelectPath(all, MyId, target.Id, out path, out why);

            string inner = WifiMesh.BuildInner(_me.Number, number, "SIG", wire);
            string firstId, token, buildWhy;
            if (WifiMesh.BuildEnvelope(_me, path, target.Pub, target.Id, inner,
                                       out firstId, out token, out buildWhy) == null)
                return false;

            IPEndPoint ep = null;
            if (firstId == target.Id) ep = target.Endpoint;
            else
            {
                foreach (WifiMeshHop h in all) if (h.Id == firstId) { ep = h.Endpoint; break; }
            }
            if (ep == null) return false;
            return SendRaw(ep, WifiMesh.SigVerb + token);
        }

        public bool SendMedia(string number, byte[] pkt)
        {
            if (!Ready || string.IsNullOrEmpty(number) || pkt == null || pkt.Length < 1) return false;

            List<WifiMeshHop> all = Snapshot();
            WifiMeshHop target = WifiMesh.FindTarget(all, MyId, number);
            if (target == null) return false;

            List<WifiMeshHop> path;
            string why;
            WifiMesh.SelectPath(all, MyId, target.Id, out path, out why);

            List<string> ids = new List<string>();
            IPEndPoint firstEp = null;
            if (path.Count == 0)
            {
                ids.Add(target.Id);
                firstEp = target.Endpoint;
            }
            else
            {
                firstEp = path[0].Endpoint;
                for (int i = 0; i < path.Count; i++) ids.Add(path[i].Id);
                ids.Add(target.Id);
            }
            if (firstEp == null) return false;

            string line = WifiMesh.BuildMedia(ids, pkt);
            if (line == null) return false;
            return SendRaw(firstEp, line);
        }

        private bool SendRaw(IPEndPoint ep, string s)
        {
            UdpClient u = _udp;
            if (u == null || ep == null) return false;
            try { byte[] b = Encoding.UTF8.GetBytes(s); u.Send(b, b.Length, ep); return true; }
            catch { return false; }
        }

        private void Loop()
        {
            while (_run)
            {
                UdpClient u = _udp;
                if (u == null) break;
                try
                {
                    IPEndPoint from = null;
                    byte[] data = u.Receive(ref from);
                    string s = Encoding.UTF8.GetString(data);
                    Handle(s);
                }
                catch (SocketException) { if (!_run) return; }
                catch { }
            }
        }

        private void Handle(string s)
        {
            try
            {
                if (WifiMesh.IsMediaFrame(s)) { HandleMedia(s); return; }
                if (WifiMesh.IsSignalFrame(s)) { HandleSignal(s.Substring(WifiMesh.SigVerb.Length)); return; }
            }
            catch { Interlocked.Increment(ref _refused); }
        }

        private void HandleSignal(string token)
        {
            if (_me == null) { Interlocked.Increment(ref _refused); return; }
            OnionHop h = Onion.Peel(_me, token);
            if (h == null) { Interlocked.Increment(ref _refused); return; }
            if (h.Expired) { Interlocked.Increment(ref _refused); return; }

            if (h.Kind == "HOP")
            {
                // forward opaque next layer; we cannot open it
                IPEndPoint ep = FindEndpoint(h.Dest);
                if (ep == null) { Interlocked.Increment(ref _refused); return; }
                if (SendRaw(ep, WifiMesh.SigVerb + h.Body)) Interlocked.Increment(ref _forwarded);
                else Interlocked.Increment(ref _refused);
                return;
            }

            if (h.Kind == "END")
            {
                if (!string.IsNullOrEmpty(h.Dest) && h.Dest != MyId) { Interlocked.Increment(ref _refused); return; }
                string from, to, kind, payload;
                if (!WifiMesh.TryParseInner(h.Body, out from, out to, out kind, out payload))
                { Interlocked.Increment(ref _refused); return; }
                if (!string.IsNullOrEmpty(to) && to != MyId)
                {
                    // `to` is the app number in SIG inner lines, or fingerprint; accept either
                    string myNum = _me == null ? "" : _me.Number;
                    if (to != myNum) { Interlocked.Increment(ref _refused); return; }
                }
                Interlocked.Increment(ref _delivered);
                Action<string, string> ev = Frame;
                if (ev != null) ev(from, payload);
                return;
            }

            Interlocked.Increment(ref _refused);
        }

        private void HandleMedia(string s)
        {
            string idsCsv; byte[] pkt;
            if (!WifiMesh.TryParseMedia(s, out idsCsv, out pkt)) { Interlocked.Increment(ref _refused); return; }
            List<string> ids = WifiMesh.SplitIds(idsCsv);

            // remove leading self ids (loop protection): we only consume OUR id
            if (ids.Count == 0) { Interlocked.Increment(ref _refused); return; }
            if (ids[0] != MyId)
            {
                // not addressed to us first; drop (no flooding)
                Interlocked.Increment(ref _refused); return;
            }
            ids.RemoveAt(0);

            if (ids.Count == 0)
            {
                Action<byte[]> ev = MediaFrame;
                if (ev != null) ev(pkt);
                Interlocked.Increment(ref _delivered);
                return;
            }

            IPEndPoint ep = FindEndpoint(ids[0]);
            if (ep == null) { Interlocked.Increment(ref _refused); return; }
            string fwd = WifiMesh.BuildMedia(ids, pkt);
            if (fwd != null && SendRaw(ep, fwd)) Interlocked.Increment(ref _mediaForwarded);
            else Interlocked.Increment(ref _refused);
        }

        private IPEndPoint FindEndpoint(string id)
        {
            if (string.IsNullOrEmpty(id)) return null;
            List<WifiMeshHop> all = Snapshot();
            for (int i = 0; i < all.Count; i++)
                if (all[i] != null && all[i].Id == id) return all[i].Endpoint;
            return null;
        }
    }
}
