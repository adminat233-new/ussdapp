using System;
using System.Collections.Generic;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Effects;

namespace UssdApp
{
    // Design-token system.
    //
    // Every token is ONE shared mutable SolidColorBrush instance. Code-built
    // elements hold references to these instances, and XAML control styles
    // resolve the same instances through Application.Resources (DynamicResource).
    // Apply() copies colors from the embedded token dictionaries
    // (Themes\Light.xaml / Themes\Dark.xaml) into the shared instances, so the
    // whole UI repaints live - no rebuild needed.
    public static class Theme
    {
        public static readonly SolidColorBrush Bg = New("#F8FAFC");
        public static readonly SolidColorBrush Panel = New("#FFFFFF");
        public static readonly SolidColorBrush Card = New("#FFFFFF");
        public static readonly SolidColorBrush CardBorder = New("#E2E8F0");
        public static readonly SolidColorBrush Chrome = New("#F1F5F9");
        public static readonly SolidColorBrush Text = New("#0F172A");
        public static readonly SolidColorBrush Subtle = New("#64748B");
        public static readonly SolidColorBrush Gray = New("#64748B");
        public static readonly SolidColorBrush Accent = New("#2563EB");
        public static readonly SolidColorBrush AccentHover = New("#1D4ED8");
        public static readonly SolidColorBrush AccentSoft = New("#EFF6FF");
        public static readonly SolidColorBrush CallBlue = New("#0084FF");
        public static readonly SolidColorBrush CallBlueHover = New("#006FD6");
        public static readonly SolidColorBrush Danger = New("#EF4444");
        public static readonly SolidColorBrush DangerHover = New("#DC2626");
        public static readonly SolidColorBrush DangerSoft = New("#FEF2F2");
        public static readonly SolidColorBrush Error = New("#DC2626");
        public static readonly SolidColorBrush Success = New("#16A34A");
        public static readonly SolidColorBrush Warn = New("#F59E0B");
        public static readonly SolidColorBrush Green = New("#16A34A");
        public static readonly SolidColorBrush Red = New("#DC2626");
        public static readonly SolidColorBrush Keypad = New("#F1F5F9");
        public static readonly SolidColorBrush KeypadHover = New("#E2E8F0");
        public static readonly SolidColorBrush KeypadPress = New("#CBD5E1");
        public static readonly SolidColorBrush Pill = New("#F1F5F9");
        public static readonly SolidColorBrush Online = New("#22C55E");

        // Transport mode switcher tokens
        public static readonly SolidColorBrush SegmentActive = New("#2563EB");
        public static readonly SolidColorBrush SegmentBg = New("#F1F5F9");

        // New v4.1 tokens matching website exactly
        public static readonly SolidColorBrush Muted = New("#CBD5E1");        // slate-300
        public static readonly SolidColorBrush AccentText = New("#1E40AF");   // blue-800
        public static readonly SolidColorBrush AccentBorder = New("#BFDBFE"); // blue-200
        public static readonly SolidColorBrush Indigo = New("#4F46E5");       // indigo-600
        public static readonly SolidColorBrush IndigoSoft = New("#EEF2FF");   // indigo-50
        public static readonly SolidColorBrush CallSoft = New("#ECFDF5");     // emerald-50
        public static readonly SolidColorBrush EndCall = New("#DC2626");      // red-600
        public static readonly SolidColorBrush NavActiveBg = New("#EFF6FF");  // blue-50
        public static readonly SolidColorBrush NavActiveText = New("#1D4ED8");// blue-700
        public static readonly SolidColorBrush KeypadBorder = New("#E2E8F0"); // slate-200
        // Chat dark panel
        public static readonly SolidColorBrush ChatPanelBg = New("#0F172A");
        public static readonly SolidColorBrush ChatPanelCard = New("#1E293B");
        public static readonly SolidColorBrush ChatPanelBorder = New("#334155");
        public static readonly SolidColorBrush ChatMsgBg = New("#1E293B");
        public static readonly SolidColorBrush ChatMsgText = New("#F1F5F9");
        public static readonly SolidColorBrush ChatInputBg = New("#1A243D");
        public static readonly SolidColorBrush ChatHeaderBg = New("#172038");
        // Video dark panel
        public static readonly SolidColorBrush VideoBg = New("#0B0F19");
        public static readonly SolidColorBrush VideoHeaderBg = New("#0F1524");
        public static readonly SolidColorBrush VideoDockBg = New("#1E293B");

        // Press wash: laid over a button while it is held, so a press
        // darkens (light theme) or lifts (dark theme) whatever colour the
        // button already is. Used by the control templates.
        public static readonly SolidColorBrush PressWash = New("#0F172A");

        // ── v5 design tokens: type, spacing, radius, elevation ───────────────
        // One scale for the whole app. Code reads these directly; XAML reads
        // them through DynamicResource (registered in Init). Values are
        // theme-independent by design - light and dark share the same grid.

        // Type scale (px)
        public static readonly double FontDisplay = 26;
        public static readonly double FontTitle = 20;
        public static readonly double FontSection = 15;
        public static readonly double FontBody = 13;
        public static readonly double FontLabel = 12;
        public static readonly double FontCaption = 11;
        public static readonly double FontOverline = 10;

        // Spacing scale (px, 4px base grid)
        public static readonly double Space1 = 4;
        public static readonly double Space2 = 8;
        public static readonly double Space3 = 12;
        public static readonly double Space4 = 16;
        public static readonly double Space5 = 24;
        public static readonly double Space6 = 32;

        // Corner radii (px). RadiusPill is "as round as it gets".
        public static readonly double RadiusSm = 8;
        public static readonly double RadiusMd = 12;
        public static readonly double RadiusLg = 16;
        public static readonly double RadiusXl = 18;
        public static readonly double RadiusPill = 999;

        // Elevation: ONE shared mutable effect per level, retuned on theme
        // switch exactly like the brushes, so every card that holds a
        // reference repaints live. CardShadow sits under page cards;
        // FloatShadow is for surfaces that must separate from the page
        // (menus, dialogs, popovers).
        public static readonly DropShadowEffect CardShadow = NewShadow();
        public static readonly DropShadowEffect FloatShadow = NewShadow();

        public static string Current = "light";
        public static event Action Changed;

        private static bool _initialized;

        private static SolidColorBrush New(string hex)
        {
            // NOT frozen: colors are mutated on theme switch so every
            // referencing element updates automatically.
            return new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        }

        // NOT frozen either: Apply() retunes it per theme (soft slate on
        // light, deeper black on dark) and every holder repaints.
        private static DropShadowEffect NewShadow()
        {
            DropShadowEffect e = new DropShadowEffect();
            e.Color = (Color)ColorConverter.ConvertFromString("#0F172A");
            e.BlurRadius = 16;
            e.Direction = 270;
            e.Opacity = 0.10;
            e.ShadowDepth = 3;
            return e;
        }

        private static DropShadowEffect CopyShadow(DropShadowEffect src)
        {
            DropShadowEffect e = new DropShadowEffect();
            e.Color = src.Color;
            e.BlurRadius = src.BlurRadius;
            e.Direction = src.Direction;
            e.Opacity = src.Opacity;
            e.ShadowDepth = src.ShadowDepth;
            return e;
        }

        private static void TuneShadow(DropShadowEffect src, DropShadowEffect dst)
        {
            // Same rule as the brushes: the theme file is the source of
            // truth, the shared instance is mutated in place so every
            // holder repaints. A missing token is skipped, not fatal.
            if (src == null || dst == null || dst.IsFrozen) return;
            dst.Color = src.Color;
            dst.BlurRadius = src.BlurRadius;
            dst.Direction = src.Direction;
            dst.Opacity = src.Opacity;
            dst.ShadowDepth = src.ShadowDepth;
        }

        // token key -> shared instance
        private static Dictionary<string, SolidColorBrush> BuildMap()
        {
            Dictionary<string, SolidColorBrush> m = new Dictionary<string, SolidColorBrush>();
            m["AppBg"] = Bg;
            m["PanelBrush"] = Panel;
            m["CardBrush"] = Card;
            m["CardBorder"] = CardBorder;
            m["ChromeBrush"] = Chrome;
            m["SidebarBg"] = Panel;
            m["HeaderBg"] = Panel;
            m["TextBrush"] = Text;
            m["SubtextBrush"] = Subtle;
            m["GrayBrush"] = Gray;
            m["MutedBrush"] = Muted;
            m["AccentBrush"] = Accent;
            m["AccentHover"] = AccentHover;
            m["AccentSoft"] = AccentSoft;
            m["AccentText"] = AccentText;
            m["AccentBorder"] = AccentBorder;
            m["IndigoBrush"] = Indigo;
            m["IndigoSoft"] = IndigoSoft;
            m["CallBrush"] = CallBlue;
            m["CallHover"] = CallBlueHover;
            m["CallSoft"] = CallSoft;
            m["DangerBrush"] = Danger;
            m["DangerHover"] = DangerHover;
            m["DangerSoft"] = DangerSoft;
            m["ErrorBrush"] = Error;
            m["EndCallBrush"] = EndCall;
            m["SuccessBrush"] = Success;
            m["WarnBrush"] = Warn;
            m["GreenBrush"] = Green;
            m["RedBrush"] = Red;
            m["KeypadBrush"] = Keypad;
            m["KeypadHover"] = KeypadHover;
            m["KeypadPress"] = KeypadPress;
            m["KeypadBorder"] = KeypadBorder;
            m["PillBrush"] = Pill;
            m["OnlineBrush"] = Online;
            m["NavActiveBg"] = NavActiveBg;
            m["NavActiveText"] = NavActiveText;
            m["ChatPanelBg"] = ChatPanelBg;
            m["ChatPanelCard"] = ChatPanelCard;
            m["ChatPanelBorder"] = ChatPanelBorder;
            m["ChatMsgBg"] = ChatMsgBg;
            m["ChatMsgText"] = ChatMsgText;
            m["ChatInputBg"] = ChatInputBg;
            m["ChatHeaderBg"] = ChatHeaderBg;
            m["VideoBg"] = VideoBg;
            m["VideoHeaderBg"] = VideoHeaderBg;
            m["VideoDockBg"] = VideoDockBg;
            m["PressWash"] = PressWash;
            return m;
        }

        // Non-brush tokens: numbers go in as plain doubles (shared, they
        // never change per theme), effects as fresh copies so XAML holds
        // its own instance - the same swap-in rule the brushes follow.
        //
        // Radii are registered as CornerRadius, NOT as doubles: XAML binds
        // them with CornerRadius="{DynamicResource RadiusMd}", and WPF does
        // not convert double -> CornerRadius (a struct). It stores the raw
        // double in the property slot and the InvalidCastException only
        // fires at the first Arrange - which killed the window at Show()
        // while every log line and the relay registration still succeeded.
        // C# keeps reading the double fields (Theme.RadiusMd) directly.
        // Font*/Space* stay doubles: bind them only where the target
        // property is double (FontSize), or use them from code.
        private static void RegisterScalars(Application app)
        {
            if (app == null) return;
            app.Resources["FontDisplay"] = FontDisplay;
            app.Resources["FontTitle"] = FontTitle;
            app.Resources["FontSection"] = FontSection;
            app.Resources["FontBody"] = FontBody;
            app.Resources["FontLabel"] = FontLabel;
            app.Resources["FontCaption"] = FontCaption;
            app.Resources["FontOverline"] = FontOverline;
            app.Resources["Space1"] = Space1;
            app.Resources["Space2"] = Space2;
            app.Resources["Space3"] = Space3;
            app.Resources["Space4"] = Space4;
            app.Resources["Space5"] = Space5;
            app.Resources["Space6"] = Space6;
            app.Resources["RadiusSm"] = new CornerRadius(RadiusSm);
            app.Resources["RadiusMd"] = new CornerRadius(RadiusMd);
            app.Resources["RadiusLg"] = new CornerRadius(RadiusLg);
            app.Resources["RadiusXl"] = new CornerRadius(RadiusXl);
            app.Resources["RadiusPill"] = new CornerRadius(RadiusPill);
            app.Resources["CardShadow"] = CopyShadow(CardShadow);
            app.Resources["FloatShadow"] = CopyShadow(FloatShadow);
        }

        public static ResourceDictionary LoadEmbedded(string fileNameNoExt)
        {
            string resName = "ussd.Themes." + fileNameNoExt + ".xaml";
            Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(resName);
            if (s == null)
                throw new InvalidOperationException("Missing embedded resource: " + resName);
            using (s)
            {
                StreamReader r = new StreamReader(s);
                string xaml = r.ReadToEnd();
                return (ResourceDictionary)XamlReader.Parse(xaml);
            }
        }

        // Load control styles + register shared brushes + apply saved theme.
        // Call once from MainWindow's constructor, before BuildUi().
        public static void Init(Application app)
        {
            if (_initialized || app == null) return;
            _initialized = true;
            Diag("Init start; Bg frozen=" + Bg.IsFrozen);
            try
            {
                ResourceDictionary styles = LoadEmbedded("Controls");
                app.Resources.MergedDictionaries.Add(styles);
                Diag("Controls added; Bg frozen=" + Bg.IsFrozen);
            }
            catch (Exception ex)
            {
                try { File.WriteAllText(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "theme_error.log"), ex.ToString()); }
                catch { }
            }
            Dictionary<string, SolidColorBrush> map = BuildMap();
            // Register FRESH copies: WPF freezes Freezables placed in
            // Application.Resources, so the shared (mutable) instances must
            // never be stored there - styles get swap-in replacements instead.
            foreach (KeyValuePair<string, SolidColorBrush> kv in map)
                app.Resources[kv.Key] = new SolidColorBrush(kv.Value.Color);
            RegisterScalars(app);
            Diag("registered " + map.Count + " token copies; Bg frozen=" + Bg.IsFrozen);

            string theme = "light";
            try
            {
                AppConfig c = AppConfig.Load();
                if (!string.IsNullOrEmpty(c.theme)) theme = c.theme;
            }
            catch { }
            Apply(theme);
            Diag("applied theme " + Current);
        }

        // Copy colors out of the named embedded token dictionary into the
        // shared instances, then notify listeners. Resilient: a frozen shared
        // instance is logged and skipped instead of crashing the app.
        public static void Apply(string name)
        {
            string file = (name != null && name.ToLowerInvariant() == "dark") ? "Dark" : "Light";
            ResourceDictionary tokens;
            try { tokens = LoadEmbedded(file); }
            catch (Exception ex) { Diag("Apply load failed: " + ex.Message); return; }
            Dictionary<string, SolidColorBrush> map = BuildMap();
            Application app = Application.Current;
            foreach (KeyValuePair<string, SolidColorBrush> kv in map)
            {
                try
                {
                    SolidColorBrush src = tokens[kv.Key] as SolidColorBrush;
                    if (src == null) continue;
                    // 1) code-built UI: mutate the shared instance (live repaint)
                    if (!kv.Value.IsFrozen) kv.Value.Color = src.Color;
                    else Diag("Frozen shared instance for token '" + kv.Key + "' - code-side color not applied.");
                    // 2) XAML styles: swap a fresh instance; DynamicResource re-resolves
                    if (app != null) app.Resources[kv.Key] = new SolidColorBrush(src.Color);
                }
                catch (Exception ex)
                {
                    Diag("Apply '" + kv.Key + "' failed: " + ex.Message);
                }
            }
            // Elevation follows the theme file, exactly like the brushes:
            // the shared instances are mutated in place (so cards that hold
            // a reference repaint live) and the registered copies are
            // refreshed for XAML holders.
            TuneShadow(tokens["CardShadow"] as DropShadowEffect, CardShadow);
            TuneShadow(tokens["FloatShadow"] as DropShadowEffect, FloatShadow);
            if (app != null)
            {
                app.Resources["CardShadow"] = CopyShadow(CardShadow);
                app.Resources["FloatShadow"] = CopyShadow(FloatShadow);
            }
            Current = (file == "Dark") ? "dark" : "light";
            if (Changed != null) Changed();
        }

        private static void Diag(string msg)
        {
            try
            {
                File.AppendAllText(
                    Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "theme_error.log"),
                    DateTime.Now.ToString("HH:mm:ss") + " " + msg + Environment.NewLine);
            }
            catch { }
        }
    }
}
