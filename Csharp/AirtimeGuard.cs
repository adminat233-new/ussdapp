using System;
using System.Globalization;
using System.IO;
using System.Text;

namespace UssdApp
{
    // =====================================================================
    // AirtimeGuard - the paid half of "free communication".
    //
    // The vision: talk to anyone for free while both sides can reach each
    // other on the app mesh, and only pay airtime when the world genuinely
    // cannot be reached that way. CallRouter already makes that choice
    // (mesh first, SIM last). This class is the brake on the paid
    // fallback: a per-day airtime budget for SIM calls, priced with the
    // user's own per-minute rate.
    //
    // It answers exactly one question - "may the SIM spend money right
    // now?" - and hands the answer to the router as EgressRequest
    // .PaidBlocked. The router applies it ONLY to the cellular path: app
    // numbers and mesh peers are free, so a spent budget must never block
    // them. Free stays free, whatever the budget says.
    //
    // Honest limits (do not oversell this):
    //   - Estimates only. The rate is a figure the user types; the app
    //     cannot read a carrier balance for any SIM, so nothing here is
    //     billing truth.
    //   - Metering needs a rate. With rate = 0 nothing can be priced, so
    //     the guard refuses to pretend it is capping and says why.
    //   - Only SIM (cellular) calls are counted. Mesh/relay calls cost
    //     nothing; a user-supplied gateway is the user's own provider.
    //   - Day rollover uses the local calendar date - moving the clock
    //     back re-opens a spent budget, the same weakness any local cap
    //     has.
    //   - State is one key=value file (airtime_guard.txt) in the profile
    //     folder, deliberately separate from AppConfig so its load/save
    //     regexes stay untouched.
    //
    // C# 5 / .NET 4.0 BCL only.
    // =====================================================================
    public static class AirtimeGuard
    {
        static readonly object _lock = new object();
        static bool _loaded;
        static double _spent;
        static string _day = "";

        // Where the state file lives. Null = the profile folder (Home.Dir).
        // Tests point it at a temp folder and put it back afterwards.
        public static string StateDir = null;

        // Settings/state. Read these only after Load(), or accept the
        // defaults: the UI and the router go through CellularAllowed /
        // StatusLine / Configure / ShouldMeter, which all load first.
        public static bool Enabled;
        public static double DailyLimit;    // money per local day; <= 0 = no cap
        public static double RatePerMinute; // money per minute; <= 0 = unknown

        public static string StatePath
        {
            get
            {
                string dir = StateDir != null ? StateDir : Home.Dir;
                return Path.Combine(dir, "airtime_guard.txt");
            }
        }

        public static double SpentToday { get { EnsureLoaded(); return _spent; } }

        // Read the state file once; later calls see the cached copy.
        public static void Load() { EnsureLoaded(); }

        // Throw the cache away and read again (tests, and the settings UI
        // when it wants a fresh view).
        public static void Reload()
        {
            lock (_lock) { _loaded = false; }
            EnsureLoaded();
        }

        static void EnsureLoaded()
        {
            lock (_lock)
            {
                if (_loaded) return;
                _loaded = true;
                Enabled = false;
                DailyLimit = 0;
                RatePerMinute = 0;
                _spent = 0;
                _day = DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
                try
                {
                    string path = StatePath;
                    if (File.Exists(path))
                    {
                        foreach (string line in File.ReadAllLines(path))
                        {
                            int i = line.IndexOf('=');
                            if (i < 1) continue;
                            string k = line.Substring(0, i).Trim();
                            string v = line.Substring(i + 1).Trim();
                            double d;
                            if (k == "enabled") Enabled = (v == "1" || v.ToLowerInvariant() == "true");
                            else if (k == "limit" && double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out d)) DailyLimit = d;
                            else if (k == "rate" && double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out d)) RatePerMinute = d;
                            else if (k == "spent" && double.TryParse(v, NumberStyles.Float, CultureInfo.InvariantCulture, out d)) _spent = d;
                            else if (k == "day" && v.Length >= 10) _day = v.Substring(0, 10);
                        }
                    }
                }
                catch { }
                RollDayLocked();
            }
        }

        static void RollDayLocked()
        {
            string today = DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            if (_day != today) { _day = today; _spent = 0; }
        }

        // Persist the whole state. Safe to call often: a call ends, a
        // setting changes - both are rare.
        public static void Save()
        {
            lock (_lock)
            {
                EnsureLoaded();
                RollDayLocked();
                try
                {
                    string path = StatePath;
                    string dir = Path.GetDirectoryName(path);
                    if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir)) Directory.CreateDirectory(dir);
                    StringBuilder sb = new StringBuilder();
                    sb.AppendLine("enabled=" + (Enabled ? "1" : "0"));
                    sb.AppendLine("limit=" + DailyLimit.ToString("0.####", CultureInfo.InvariantCulture));
                    sb.AppendLine("rate=" + RatePerMinute.ToString("0.####", CultureInfo.InvariantCulture));
                    sb.AppendLine("day=" + _day);
                    sb.AppendLine("spent=" + _spent.ToString("0.####", CultureInfo.InvariantCulture));
                    File.WriteAllText(path, sb.ToString());
                }
                catch { }
            }
        }

        // The settings UI's Apply button. Validation (cap > 0, rate > 0
        // when enabling) lives at the call site so the user gets the
        // reason on screen; the router only ever sees the verdict.
        public static void Configure(bool enabled, double limit, double rate)
        {
            lock (_lock)
            {
                EnsureLoaded();
                Enabled = enabled;
                DailyLimit = limit < 0 ? 0 : limit;
                RatePerMinute = rate < 0 ? 0 : rate;
                Save();
            }
        }

        // True when there is anything to meter at all - used before a call
        // ends so an untouched guard file is never even read for people who
        // never turned this on.
        public static bool ShouldMeter()
        {
            EnsureLoaded();
            return Enabled || RatePerMinute > 0;
        }

        // May a SIM call leave right now? Free paths never ask. When the
        // answer is no, why holds the sentence to show the user verbatim.
        public static bool CellularAllowed(out string why)
        {
            why = "";
            EnsureLoaded();
            lock (_lock)
            {
                RollDayLocked();
                if (!Enabled) return true;
                if (DailyLimit <= 0)
                {
                    why = "The airtime guard is on but no daily cap is set.";
                    return true;
                }
                if (RatePerMinute <= 0)
                {
                    // Nothing can be priced, therefore nothing can be
                    // capped. Say so instead of pretending.
                    why = "The airtime guard is on but no per-minute rate is set, so SIM calls cannot be priced.";
                    return true;
                }
                double floor = RatePerMinute; // the price of one more minute
                if (_spent + floor > DailyLimit)
                {
                    why = "Airtime guard: today's cap of " + Fmt(DailyLimit) + " is used up (" +
                          Fmt(_spent) + " spent, the next minute costs " + Fmt(floor) + ").";
                    return false;
                }
                return true;
            }
        }

        // Price a finished SIM call against today's budget. minutes is the
        // call's duration; the cost is minutes x rate. Returns the line to
        // put in the log.
        public static string RecordCellular(double minutes)
        {
            EnsureLoaded();
            lock (_lock)
            {
                RollDayLocked();
                if (RatePerMinute <= 0)
                    return "Airtime guard: no per-minute rate is set, so this call was not priced " +
                           "(Settings > Communication).";
                if (minutes < 0) minutes = 0;
                double cost = minutes * RatePerMinute;
                _spent += cost;
                Save();
                string cap = DailyLimit > 0 ? " of " + Fmt(DailyLimit) + " cap" : " (no cap set)";
                return "Airtime guard: +" + Fmt(cost) + " for " +
                       minutes.ToString("0.0", CultureInfo.InvariantCulture) + " min - " +
                       Fmt(_spent) + cap + " today.";
            }
        }

        // One sentence for the settings screen and the status bar.
        public static string StatusLine()
        {
            EnsureLoaded();
            lock (_lock)
            {
                RollDayLocked();
                string spent = Fmt(_spent);
                if (!Enabled)
                {
                    if (RatePerMinute <= 0)
                        return "Airtime guard off - SIM calls are unmetered. Mesh and relay calls are always free.";
                    return "Airtime guard off - metering at " + Fmt(RatePerMinute) + "/min, " + spent +
                           " spent today. Mesh and relay calls are always free.";
                }
                if (RatePerMinute <= 0)
                    return "Airtime guard ON but no per-minute rate is set, so SIM calls cannot be priced. " +
                           "Set the rate to enforce the cap.";
                string cap = DailyLimit > 0 ? Fmt(DailyLimit) : "no cap";
                return "Airtime guard ON: " + spent + " of " + cap + " spent today at " +
                       Fmt(RatePerMinute) + "/min - SIM calls stop at the cap; mesh stays free.";
            }
        }

        // Money display: always two decimals, always invariant, so a log
        // line reads the same on every machine.
        static string Fmt(double d)
        {
            return d.ToString("0.00", CultureInfo.InvariantCulture);
        }
    }
}
