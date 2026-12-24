using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Shapes;
using Microsoft.Win32;

[assembly: System.Reflection.AssemblyTitle("Lyrisp Setup")]
[assembly: System.Reflection.AssemblyDescription("Lyrisp Desktop Installer")]
[assembly: System.Reflection.AssemblyCompany("Lyrisp Audio")]
[assembly: System.Reflection.AssemblyProduct("Lyrisp")]
[assembly: System.Reflection.AssemblyVersion("0.1.0.0")]
[assembly: System.Reflection.AssemblyFileVersion("0.1.0.0")]

namespace ZennithInstaller
{
    internal static class NativeDwm
    {
        [StructLayout(LayoutKind.Sequential)]
        private struct AccentPolicy
        {
            public int AccentState;
            public int AccentFlags;
            public int GradientColor;
            public int AnimationId;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct WindowCompositionAttributeData
        {
            public int Attribute;
            public IntPtr Data;
            public int SizeOfData;
        }

        [DllImport("user32.dll")]
        private static extern int SetWindowCompositionAttribute(IntPtr hwnd, ref WindowCompositionAttributeData data);

        [DllImport("dwmapi.dll")]
        private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

        public static void EnableLiquidGlass(Window win)
        {
            var helper = new System.Windows.Interop.WindowInteropHelper(win);
            IntPtr hwnd = helper.Handle;
            if (hwnd == IntPtr.Zero) return;

            // Rounded corners on Windows 11
            int cornerPref = 2; // DWMWCP_ROUND
            DwmSetWindowAttribute(hwnd, 33, ref cornerPref, sizeof(int));

            // Light mode title/backdrop for White Liquid Glass
            int dark = 0;
            DwmSetWindowAttribute(hwnd, 20, ref dark, sizeof(int));

            // Enable bright frosted Acrylic blur behind window
            var accent = new AccentPolicy
            {
                AccentState = 4, // ACCENT_ENABLE_ACRYLICBLURBEHIND
                AccentFlags = 2,
                GradientColor = unchecked((int)0xCCF4F7FC) // Translucent icy-white frosted glass
            };
            int size = Marshal.SizeOf(accent);
            IntPtr ptr = Marshal.AllocHGlobal(size);
            try
            {
                Marshal.StructureToPtr(accent, ptr, false);
                var data = new WindowCompositionAttributeData
                {
                    Attribute = 19, // WCA_ACCENT_POLICY
                    SizeOfData = size,
                    Data = ptr
                };
                SetWindowCompositionAttribute(hwnd, ref data);
            }
            finally
            {
                Marshal.FreeHGlobal(ptr);
            }
        }
    }

    public class InstallerWindow : Window
    {
        private readonly string _edition;
        private readonly string _payloadZip;
        private bool _isThai = true;
        private int _step = 0; // 0=Lang/Welcome, 1=License, 2=Components, 3=Location, 4=Installing, 5=Finish

        private readonly TextBlock _lblBadge = new TextBlock();
        private readonly TextBlock _lblTitle = new TextBlock();
        private readonly TextBlock _lblSubtitle = new TextBlock();
        private readonly ContentControl _pageHost = new ContentControl();
        private readonly Button _btnBack = new Button();
        private readonly Button _btnNext = new Button();
        private readonly Button _btnCancel = new Button();
        private readonly Border[] _stepDots = new Border[5];

        // State
        private bool _licenseAccepted = false;
        private bool _installDeluxe = false;
        private bool _installLlm = false;
        private bool _createShortcut = true;
        private bool _launchAfter = true;
        private string _installDir = System.IO.Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Programs", "Lyrisp");

        // Dynamic controls
        private ProgressBar _progressBar;
        private TextBlock _progressText;
        private TextBlock _progressSubText;
        private TextBox _detailLogBox;
        private TextBox _dirBox;
        private Process _activeChildProc;
        private volatile bool _cancelRequested = false;

        public InstallerWindow(string edition, string payloadZip)
        {
            _edition = string.IsNullOrWhiteSpace(edition) ? "unified" : edition.ToLowerInvariant();
            _installDeluxe = (_edition == "deluxe");
            _payloadZip = payloadZip ?? "";

            Title = "Lyrisp Setup";
            Width = 760;
            Height = 510;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;
            ResizeMode = ResizeMode.NoResize;
            FontFamily = new FontFamily("Segoe UI, Leelawadee UI, sans-serif");

            SourceInitialized += (s, e) => NativeDwm.EnableLiquidGlass(this);
            Closing += (s, e) => { _cancelRequested = true; KillActiveChild(); };
            Content = BuildRootVisual();
            RenderStep();
        }

        private string T(string th, string en) { return _isThai ? th : en; }

        private UIElement BuildRootVisual()
        {
            var outerBorder = new Border
            {
                CornerRadius = new CornerRadius(22),
                BorderThickness = new Thickness(1.4),
                BorderBrush = new LinearGradientBrush(
                    Color.FromArgb(245, 255, 255, 255),
                    Color.FromArgb(160, 186, 210, 245),
                    45),
                Background = new LinearGradientBrush(
                    Color.FromArgb(228, 250, 252, 255),
                    Color.FromArgb(236, 236, 243, 252),
                    135),
                ClipToBounds = true
            };

            var rootGrid = new Grid();

            // Soft pastel Liquid Glass specular glow blobs
            var glowCanvas = new Canvas { IsHitTestVisible = false };
            var blob1 = new Ellipse
            {
                Width = 360, Height = 360,
                Fill = new RadialGradientBrush(Color.FromArgb(95, 125, 211, 252), Color.FromArgb(0, 125, 211, 252))
            };
            Canvas.SetLeft(blob1, -90);
            Canvas.SetTop(blob1, -110);
            var blob2 = new Ellipse
            {
                Width = 360, Height = 360,
                Fill = new RadialGradientBrush(Color.FromArgb(80, 196, 181, 253), Color.FromArgb(0, 196, 181, 253))
            };
            Canvas.SetRight(blob2, -100);
            Canvas.SetBottom(blob2, -120);
            glowCanvas.Children.Add(blob1);
            glowCanvas.Children.Add(blob2);
            rootGrid.Children.Add(glowCanvas);

            var mainLayout = new Grid { Margin = new Thickness(28, 22, 28, 24) };
            mainLayout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); // Titlebar
            mainLayout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); // Header
            mainLayout.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) }); // Body
            mainLayout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); // Footer

            // Top bar (draggable)
            var topBar = new Grid { Margin = new Thickness(0, 0, 0, 16), Background = Brushes.Transparent };
            topBar.MouseLeftButtonDown += (s, e) => { if (e.ButtonState == MouseButtonState.Pressed) DragMove(); };

            var brandStack = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            UIElement logoElement;
            try
            {
                var asm = System.Reflection.Assembly.GetExecutingAssembly();
                using (var stream = asm.GetManifestResourceStream("lyrisp-icon.png"))
                {
                    if (stream != null)
                    {
                        var bmp = new System.Windows.Media.Imaging.BitmapImage();
                        bmp.BeginInit();
                        bmp.CacheOption = System.Windows.Media.Imaging.BitmapCacheOption.OnLoad;
                        bmp.StreamSource = stream;
                        bmp.EndInit();
                        bmp.Freeze();
                        try { this.Icon = bmp; } catch { }
                        logoElement = new Image
                        {
                            Source = bmp,
                            Width = 36,
                            Height = 36,
                            Stretch = Stretch.UniformToFill
                        };
                    }
                    else
                    {
                        logoElement = new TextBlock { Text = "L", FontSize = 18, FontWeight = FontWeights.Bold, Foreground = Brushes.Black, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
                    }
                }
            }
            catch
            {
                logoElement = new TextBlock { Text = "L", FontSize = 18, FontWeight = FontWeights.Bold, Foreground = Brushes.Black, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            }
            var logoPill = new Border
            {
                Width = 36, Height = 36, CornerRadius = new CornerRadius(10),
                Background = Brushes.White,
                BorderThickness = new Thickness(1),
                BorderBrush = new SolidColorBrush(Color.FromArgb(180, 226, 232, 240)),
                Margin = new Thickness(0, 0, 12, 0),
                ClipToBounds = true,
                Child = logoElement
            };
            brandStack.Children.Add(logoPill);

            var titleCol = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            titleCol.Children.Add(new TextBlock
            {
                Text = "Lyrisp", FontSize = 16, FontWeight = FontWeights.SemiBold, Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42))
            });
            _lblBadge.FontSize = 11;
            _lblBadge.Foreground = new SolidColorBrush(Color.FromRgb(71, 85, 105));
            titleCol.Children.Add(_lblBadge);
            brandStack.Children.Add(titleCol);
            topBar.Children.Add(brandStack);

            // Step dots + Close button on right
            var rightTop = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
            for (int i = 0; i < 5; i++)
            {
                _stepDots[i] = new Border
                {
                    Width = 8, Height = 8, CornerRadius = new CornerRadius(4),
                    Margin = new Thickness(3, 0, 3, 0),
                    Background = new SolidColorBrush(Color.FromArgb(65, 15, 23, 42))
                };
                rightTop.Children.Add(_stepDots[i]);
            }
            var closeBtn = MakeGhostButton("✕", 32, 28);
            closeBtn.Margin = new Thickness(14, 0, 0, 0);
            closeBtn.Click += (s, e) => Close();
            rightTop.Children.Add(closeBtn);
            topBar.Children.Add(rightTop);
            Grid.SetRow(topBar, 0);
            mainLayout.Children.Add(topBar);

            // Header
            var headerCol = new StackPanel { Margin = new Thickness(0, 0, 0, 14) };
            _lblTitle.FontSize = 23;
            _lblTitle.FontWeight = FontWeights.SemiBold;
            _lblTitle.Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42));
            _lblSubtitle.FontSize = 13;
            _lblSubtitle.Foreground = new SolidColorBrush(Color.FromRgb(71, 85, 105));
            _lblSubtitle.Margin = new Thickness(0, 4, 0, 0);
            _lblSubtitle.TextWrapping = TextWrapping.Wrap;
            headerCol.Children.Add(_lblTitle);
            headerCol.Children.Add(_lblSubtitle);
            Grid.SetRow(headerCol, 1);
            mainLayout.Children.Add(headerCol);

            // Bright Frosted White Glass Body Card
            var glassBody = new Border
            {
                CornerRadius = new CornerRadius(16),
                BorderThickness = new Thickness(1.2),
                BorderBrush = new SolidColorBrush(Color.FromArgb(220, 255, 255, 255)),
                Background = new SolidColorBrush(Color.FromArgb(155, 255, 255, 255)),
                Padding = new Thickness(20, 18, 20, 18),
                Child = _pageHost
            };
            Grid.SetRow(glassBody, 2);
            mainLayout.Children.Add(glassBody);

            // Footer Buttons
            var footer = new Grid { Margin = new Thickness(0, 18, 0, 0) };
            _btnCancel.Content = T("ยกเลิก", "Cancel");
            StyleSecondaryButton(_btnCancel, 96, 36);
            _btnCancel.HorizontalAlignment = HorizontalAlignment.Left;
            _btnCancel.Click += (s, e) => Close();
            footer.Children.Add(_btnCancel);

            var navRight = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
            StyleSecondaryButton(_btnBack, 100, 36);
            _btnBack.Margin = new Thickness(0, 0, 10, 0);
            _btnBack.Click += (s, e) => { if (_step > 0 && _step < 4) { _step--; RenderStep(); } };
            navRight.Children.Add(_btnBack);

            StylePrimaryButton(_btnNext, 132, 36);
            _btnNext.Click += OnNextClicked;
            navRight.Children.Add(_btnNext);
            footer.Children.Add(navRight);

            Grid.SetRow(footer, 3);
            mainLayout.Children.Add(footer);

            rootGrid.Children.Add(mainLayout);
            outerBorder.Child = rootGrid;
            return outerBorder;
        }

        private void RenderStep()
        {
            _lblBadge.Text = "Windows Setup · v0.1";
            _btnCancel.Content = T("ยกเลิก", "Cancel");
            _btnBack.Content = T("ย้อนกลับ", "Back");

            for (int i = 0; i < 5; i++)
            {
                bool active = i == Math.Min(_step, 4);
                bool done = i < _step;
                _stepDots[i].Width = active ? 22 : 8;
                _stepDots[i].Background = active
                    ? new SolidColorBrush(Color.FromRgb(14, 165, 233))
                    : new SolidColorBrush(done ? Color.FromArgb(160, 14, 165, 233) : Color.FromArgb(55, 15, 23, 42));
            }

            _btnBack.Visibility = (_step > 0 && _step < 4) ? Visibility.Visible : Visibility.Collapsed;
            _btnCancel.Visibility = (_step < 4) ? Visibility.Visible : Visibility.Collapsed;
            _btnNext.IsEnabled = true;

            switch (_step)
            {
                case 0:
                    _lblTitle.Text = T("ยินดีต้อนรับสู่ Lyrisp", "Welcome to Lyrisp");
                    _lblSubtitle.Text = T("เลือกภาษาที่ต้องการใช้งานและเริ่มต้นการติดตั้งด้วย Liquid Glass Setup",
                                          "Choose your preferred language and begin the Liquid Glass installation.");
                    _btnNext.Content = T("ถัดไป", "Next");
                    _pageHost.Content = BuildStepWelcome();
                    break;
                case 1:
                    _lblTitle.Text = T("ข้อตกลงการใช้งานและความเป็นส่วนตัว", "License & Privacy Agreement");
                    _lblSubtitle.Text = T("โปรดอ่านรายละเอียดสิทธิ์การใช้งานและข้อมูลที่เราเก็บก่อนติดตั้ง",
                                          "Please review the license terms and what data Lyrisp collects before installing.");
                    _btnNext.Content = T("ถัดไป", "Next");
                    _btnNext.IsEnabled = _licenseAccepted;
                    _pageHost.Content = BuildStepLicense();
                    break;
                case 2:
                    _lblTitle.Text = T("เลือกส่วนประกอบ", "Choose Components");
                    _lblSubtitle.Text = T("เลือกรายการที่ต้องการติดตั้งบนเครื่องของคุณ",
                                          "Select the components you want to install on your PC.");
                    _btnNext.Content = T("ถัดไป", "Next");
                    _pageHost.Content = BuildStepComponents();
                    break;
                case 3:
                    _lblTitle.Text = T("เลือกโฟลเดอร์ติดตั้ง", "Install Location");
                    _lblSubtitle.Text = T("ติดตั้งในบัญชีผู้ใช้ปัจจุบันโดยไม่ต้องขอสิทธิ์แอดมิน",
                                          "Installs cleanly for your user account without requiring UAC elevation.");
                    _btnNext.Content = T("ติดตั้งเลย", "Install");
                    _pageHost.Content = BuildStepLocation();
                    break;
                case 4:
                    _lblTitle.Text = T("กำลังติดตั้ง Lyrisp...", "Installing Lyrisp...");
                    _lblSubtitle.Text = T("กรุณารอสักครู่ ระบบกำลังเตรียมไฟล์และสร้างทางลัดให้คุณ",
                                          "Please wait while files are extracted and shortcuts are created.");
                    _btnNext.Visibility = Visibility.Collapsed;
                    _pageHost.Content = BuildStepInstalling();
                    StartInstallAsync();
                    break;
                case 5:
                    _lblTitle.Text = T("ติดตั้งเสร็จสมบูรณ์!", "Installation Complete!");
                    _lblSubtitle.Text = T("Lyrisp พร้อมใช้งานแล้วบนเครื่องของคุณ",
                                          "Lyrisp has been installed and is ready to launch.");
                    _btnNext.Visibility = Visibility.Visible;
                    _btnNext.Content = T("เสร็จสิ้น", "Finish");
                    _pageHost.Content = BuildStepFinish();
                    break;
            }
        }

        private UIElement BuildStepWelcome()
        {
            var stack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            stack.Children.Add(new TextBlock
            {
                Text = T("เลือกภาษาของตัวติดตั้งและตัวแอป (Language):", "Select Installer & App Language:"),
                Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42)), FontSize = 14, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 12)
            });

            var langRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 18) };
            var btnTh = MakeChoicePill("ไทย (Thai)", _isThai);
            var btnEn = MakeChoicePill("English", !_isThai);
            btnTh.Click += (s, e) => { _isThai = true; RenderStep(); };
            btnEn.Click += (s, e) => { _isThai = false; RenderStep(); };
            btnTh.Margin = new Thickness(0, 0, 10, 0);
            langRow.Children.Add(btnTh);
            langRow.Children.Add(btnEn);
            stack.Children.Add(langRow);

            var infoCard = new Border
            {
                CornerRadius = new CornerRadius(12),
                Background = new SolidColorBrush(Color.FromArgb(30, 14, 165, 233)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(85, 14, 165, 233)),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(14, 12, 14, 12),
                Child = new TextBlock
                {
                    Text = _edition == "unified"
                        ? T("• ตัวติดตั้งเดียวครบ: เลือกใช้โหมด Standard (เบา เปิดเร็ว) หรือติ๊กเพิ่ม Deluxe Audio AI (แยก 4 เสียง Demucs v4 + CUE-DETR) ได้ในขั้นตอนถัดไป",
                            "• All-in-one installer: Choose Standard (fast, lightweight) or add Deluxe Audio AI (Demucs v4 4-stem & CUE-DETR) in the next step.")
                        : (_edition == "deluxe"
                            ? T("• เวอร์ชัน Deluxe: รวม Lyrisp Desktop + เอ็นจินเสียง + AI แยกเสียง/AutoMix (ติดตั้งแพ็กเกจ AI เพิ่มอัตโนมัติเมื่อเปิดครั้งแรก)",
                                "• Deluxe Edition: Lyrisp Desktop + Audio Engine + AI Stem/AutoMix support (AI packages auto-setup on first launch).")
                            : T("• เวอร์ชัน Standard: รวม Lyrisp Desktop + เอ็นจินเสียง + ตัวเล่น/แปลเนื้อเพลงแบบเบา ประหยัดพื้นที่เครื่อง",
                                "• Standard Edition: Lyrisp Desktop + lightweight Audio & Lyrics engine.")),
                    Foreground = new SolidColorBrush(Color.FromRgb(30, 41, 59)),
                    FontSize = 13, TextWrapping = TextWrapping.Wrap
                }
            };
            stack.Children.Add(infoCard);
            return stack;
        }

        private UIElement BuildStepLicense()
        {
            var grid = new Grid();
            grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

            var licBox = new TextBox
            {
                IsReadOnly = true,
                TextWrapping = TextWrapping.Wrap,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Background = new SolidColorBrush(Color.FromArgb(205, 255, 255, 255)),
                Foreground = new SolidColorBrush(Color.FromRgb(30, 41, 59)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(90, 148, 163, 184)),
                Padding = new Thickness(12),
                FontSize = 12,
                Text = T(
                    "ข้อตกลงการใช้งานและนโยบายความเป็นส่วนตัว — Lyrisp Desktop (v0.1)\n" +
                    "Copyright (c) 2026 Lyrisp Audio · สัญญาอนุญาต GPL-3.0\n\n" +
                    "1. ข้อมูลที่แอปเก็บเพื่อปรับปรุงคุณภาพ (แบบไม่ระบุตัวตนเท่านั้น)\n" +
                    "• รหัสเครื่องแบบแฮช (Anonymous Device Hash): ระบบสร้างรหัสสุ่มในเครื่องแล้วแปลงด้วย SHA-256 เพื่อแยกสถิติโดยไม่ผูกกับชื่อจริง อีเมล หรือบัญชีส่วนตัวของคุณ\n" +
                    "• สถิติการฟังเพลง (Listening Stats / Replay): จำนวนครั้งที่เล่น, ระยะเวลาฟัง, ชื่อเพลง/ศิลปิน/แนวเพลง และช่วงเวลาที่ฟัง (เมื่อเปิดใช้งาน Online Sync)\n" +
                    "• ข้อมูลการมิกซ์เพลง (AutoMix ML & Feedback): ค่าจังหวะ BPM, ความต่างคีย์, ระยะ Crossfade, โหมด DJ, การกดข้ามเพลงเร็ว (<10 วิ) และผลโหวต Smooth/Clashing เพื่อใช้เทรนระบบ AutoMix ให้มิกซ์เนียนขึ้น\n" +
                    "• เนื้อเพลงและรายงานปัญหา: ฉบับร่างคำแปลเนื้อเพลง, รายชื่อเพลงที่หาเนื้อไม่เจอ และรายงานบั๊ก/ปกเคลื่อนไหวผิดที่คุณกดส่งเอง (แนบเวอร์ชันแอปและระบบปฏิบัติการ)\n" +
                    "• การเชื่อมต่อภายนอก: เช็กอัปเดตและพจนานุกรมคำแสลงจากหลังบ้าน Lyrisp และดึงเนื้อเพลง/ปกเคลื่อนไหวจากแหล่งที่อนุญาต (YouTube Music, Apple Music, Spotify Canvas, LRCLIB ฯลฯ)\n\n" +
                    "2. ข้อมูลที่เรา \"ไม่เก็บ\" และเก็บไว้ในเครื่องคุณเท่านั้น\n" +
                    "• ไม่เก็บชื่อจริง, อีเมล, รหัสผ่าน, เบอร์โทร, พิกัด GPS, หรือไฟล์ส่วนตัวในเครื่องของคุณ\n" +
                    "• Token ของ Spotify (OAuth PKCE) และ API Key ของ AI (กรณีคุณกรอกเอง) ถูกเข้ารหัสแบบ AES-256-GCM และเก็บไว้เฉพาะในเครื่องคุณ ไม่ถูกส่งไปยังเซิร์ฟเวอร์ของ Lyrisp\n" +
                    "• โมเดล AI ในเครื่อง (Ollama / Gemma 4 หากเลือกติดตั้ง) ประมวลผลในเครื่องคุณ 100% (127.0.0.1)\n\n" +
                    "3. สิทธิ์ในการควบคุมของคุณ\n" +
                    "• คุณสามารถปิดการส่งสถิติออนไลน์ได้ตลอดเวลาในหน้า ตั้งค่า (Settings) → Online Telemetry Sync\n" +
                    "• ซอฟต์แวร์นี้ให้บริการ \"ตามสภาพที่เป็นอยู่\" (AS IS) โดยไม่มีการรับประกันใด ๆ และสามารถถอนการติดตั้งได้ทุกเมื่อผ่าน Windows Installed Apps",

                    "Lyrisp Desktop — Software License & Privacy Notice (v0.1)\n" +
                    "Copyright (c) 2026 Lyrisp Audio · GPL-3.0 License\n\n" +
                    "1. Data We Collect (Anonymous Only — Used to Improve Lyrisp)\n" +
                    "• Anonymous Device Hash: A locally generated random ID hashed with SHA-256 to separate stats without linking to your name, email, or personal identity.\n" +
                    "• Listening Stats (Replay): Play counts, listening duration, track/artist/genre totals, and listening hours (when Online Sync is enabled).\n" +
                    "• AutoMix ML & Feedback: Track BPM, key difference, crossfade timing, DJ mode, early skips (<10s), and Smooth/Clashing votes used to improve AutoMix transitions.\n" +
                    "• Lyrics & User Reports: AI lyrics translation drafts, missing-lyrics reports, and issue/bad-artwork reports you submit (including app version and OS name).\n" +
                    "• Online Lookups: Checks for updates & slang dictionary from the Lyrisp backend, and fetches music/lyrics/motion artwork from trusted providers (YouTube Music, Apple Music, Spotify Canvas, LRCLIB, etc.).\n\n" +
                    "2. What We NEVER Collect (Stays Strictly on Your Device)\n" +
                    "• We do NOT collect your real name, email, passwords, phone number, GPS location, or personal files.\n" +
                    "• Spotify OAuth PKCE tokens and optional personal AI API keys are encrypted at rest with AES-256-GCM locally on your PC and are NEVER sent to Lyrisp servers.\n" +
                    "• Local LLM translation (Ollama / Gemma 4, if installed) runs 100% locally on 127.0.0.1.\n\n" +
                    "3. Your Control & Disclaimer\n" +
                    "• You can turn off Online Telemetry Sync at any time in Settings.\n" +
                    "• THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND. You may uninstall Lyrisp at any time via Windows Installed Apps."
                )
            };
            Grid.SetRow(licBox, 0);
            grid.Children.Add(licBox);

            var chk = new CheckBox
            {
                IsChecked = _licenseAccepted,
                Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42)),
                FontSize = 12.5,
                Margin = new Thickness(0, 12, 0, 0),
                Content = T(
                    "ฉันได้อ่านและยอมรับข้อตกลงการใช้งาน รวมถึงนโยบายการเก็บข้อมูลแบบไม่ระบุตัวตนข้างต้น",
                    "I have read and accept the License Agreement and Anonymous Privacy Notice above"
                )
            };
            chk.Checked += (s, e) => { _licenseAccepted = true; _btnNext.IsEnabled = true; };
            chk.Unchecked += (s, e) => { _licenseAccepted = false; _btnNext.IsEnabled = false; };
            Grid.SetRow(chk, 1);
            grid.Children.Add(chk);
            return grid;
        }

        private UIElement BuildStepComponents()
        {
            var stack = new StackPanel();
            var darkText = new SolidColorBrush(Color.FromRgb(15, 23, 42));
            var coreChk = new CheckBox
            {
                IsChecked = true, IsEnabled = false, Foreground = darkText, FontSize = 14, FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(0, 4, 0, 10),
                Content = T("Lyrisp Desktop + Audio Engine (จำเป็น)", "Lyrisp Desktop + Audio Engine (Required)")
            };
            stack.Children.Add(coreChk);

            var deluxeChk = new CheckBox
            {
                IsChecked = _installDeluxe,
                Foreground = new SolidColorBrush(Color.FromRgb(3, 105, 161)),
                FontSize = 13.5,
                Margin = new Thickness(0, 0, 0, 10),
                Content = T("DJ Smart Mix (AI 4-Stem Demucs v4 + CUE-DETR — โหลดเพิ่ม ~3.8 GB หลังแตกไฟล์เสร็จ; แนะนำ RAM 16 GB / GPU > 4 GB)",
                            "DJ Smart Mix (AI 4-Stem Demucs v4 + CUE-DETR — ~3.8 GB download right after extraction; 16 GB RAM / 4 GB+ VRAM rec.)")
            };
            deluxeChk.Checked += (s, e) => _installDeluxe = true;
            deluxeChk.Unchecked += (s, e) => _installDeluxe = false;
            stack.Children.Add(deluxeChk);

            var llmChk = new CheckBox
            {
                IsChecked = _installLlm, Foreground = darkText, FontSize = 14,
                Margin = new Thickness(0, 0, 0, 10),
                Content = T("ติดตั้งโมเดล AI แปลเพลงในเครื่อง (Ollama + Gemma 4 ~4.2 GB, แนะนำ GPU VRAM > 4 GB)",
                            "Install Local LLM Lyrics Translator (Ollama + Gemma 4 ~4.2 GB, GPU VRAM > 4 GB)")
            };
            llmChk.Checked += (s, e) => _installLlm = true;
            llmChk.Unchecked += (s, e) => _installLlm = false;
            stack.Children.Add(llmChk);

            var scChk = new CheckBox
            {
                IsChecked = _createShortcut, Foreground = darkText, FontSize = 13,
                Content = T("สร้างไอคอน Lyrisp บนหน้า Desktop", "Create Lyrisp Desktop Shortcut")
            };
            scChk.Checked += (s, e) => _createShortcut = true;
            scChk.Unchecked += (s, e) => _createShortcut = false;
            stack.Children.Add(scChk);

            return stack;
        }

        private UIElement BuildStepLocation()
        {
            var stack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            stack.Children.Add(new TextBlock
            {
                Text = T("โฟลเดอร์ปลายทาง (Destination Folder):", "Destination Folder:"),
                Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42)), FontSize = 14, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 10)
            });

            var row = new Grid();
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            _dirBox = new TextBox
            {
                Text = _installDir,
                Padding = new Thickness(10, 8, 10, 8),
                Background = new SolidColorBrush(Color.FromArgb(200, 255, 255, 255)),
                Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(120, 148, 163, 184)),
                FontSize = 13
            };
            _dirBox.TextChanged += (s, e) => _installDir = _dirBox.Text.Trim();
            Grid.SetColumn(_dirBox, 0);
            row.Children.Add(_dirBox);

            var browseBtn = MakeGhostButton(T("เลือก...", "Browse..."), 96, 36);
            browseBtn.Margin = new Thickness(10, 0, 0, 0);
            browseBtn.Click += (s, e) =>
            {
                using (var dlg = new System.Windows.Forms.FolderBrowserDialog { SelectedPath = _installDir })
                {
                    if (dlg.ShowDialog() == System.Windows.Forms.DialogResult.OK)
                    {
                        _installDir = System.IO.Path.Combine(dlg.SelectedPath, "Lyrisp");
                        _dirBox.Text = _installDir;
                    }
                }
            };
            Grid.SetColumn(browseBtn, 1);
            row.Children.Add(browseBtn);
            stack.Children.Add(row);
            return stack;
        }

        private UIElement BuildStepInstalling()
        {
            var stack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            _progressText = new TextBlock
            {
                Text = T("กำลังเตรียมไฟล์ติดตั้ง...", "Preparing installation..."),
                Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42)), FontSize = 14, FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(0, 0, 0, 12), TextTrimming = TextTrimming.CharacterEllipsis
            };
            _progressBar = new ProgressBar
            {
                Height = 12, Minimum = 0, Maximum = 100, Value = 10,
                Foreground = new SolidColorBrush(Color.FromRgb(14, 165, 233)),
                Background = new SolidColorBrush(Color.FromArgb(60, 148, 163, 184)),
                BorderThickness = new Thickness(0)
            };
            _progressSubText = new TextBlock
            {
                Text = "",
                Foreground = new SolidColorBrush(Color.FromRgb(71, 85, 105)), FontSize = 12,
                Margin = new Thickness(0, 10, 0, 8)
            };
            _detailLogBox = new TextBox
            {
                IsReadOnly = true,
                Height = 96,
                FontFamily = new FontFamily("Consolas"),
                FontSize = 11,
                Foreground = new SolidColorBrush(Color.FromRgb(30, 41, 59)),
                Background = new SolidColorBrush(Color.FromArgb(200, 241, 245, 249)),
                BorderBrush = new SolidColorBrush(Color.FromRgb(203, 213, 225)),
                BorderThickness = new Thickness(1),
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
                TextWrapping = TextWrapping.NoWrap,
                Padding = new Thickness(8, 6, 8, 6)
            };
            var detailExpander = new Expander
            {
                Header = T("คลิกเพื่อดูรายละเอียดการทำงาน", "Click to view installation details"),
                Foreground = new SolidColorBrush(Color.FromRgb(51, 65, 85)),
                FontSize = 12,
                IsExpanded = false,
                Content = _detailLogBox,
                Margin = new Thickness(0, 4, 0, 0)
            };
            stack.Children.Add(_progressText);
            stack.Children.Add(_progressBar);
            stack.Children.Add(_progressSubText);
            stack.Children.Add(detailExpander);
            return stack;
        }

        private void AppendInstallLog(string line)
        {
            if (string.IsNullOrWhiteSpace(line)) return;
            Dispatcher.BeginInvoke(new Action(() =>
            {
                if (_detailLogBox == null) return;
                if (_detailLogBox.Text.Length > 12000)
                {
                    _detailLogBox.Text = _detailLogBox.Text.Substring(_detailLogBox.Text.Length - 6000);
                }
                _detailLogBox.AppendText(line + Environment.NewLine);
                _detailLogBox.ScrollToEnd();
            }));
        }

        private UIElement BuildStepFinish()
        {
            var stack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            stack.Children.Add(new TextBlock
            {
                Text = T("ติดตั้งลงที่: ", "Installed to: ") + _installDir,
                Foreground = new SolidColorBrush(Color.FromRgb(51, 65, 85)),
                FontSize = 13, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 14)
            });
            var launchChk = new CheckBox
            {
                IsChecked = _launchAfter, Foreground = new SolidColorBrush(Color.FromRgb(15, 23, 42)), FontSize = 14,
                Content = T("เปิดโปรแกรม Lyrisp ทันที", "Launch Lyrisp now")
            };
            launchChk.Checked += (s, e) => _launchAfter = true;
            launchChk.Unchecked += (s, e) => _launchAfter = false;
            stack.Children.Add(launchChk);
            return stack;
        }

        private void OnNextClicked(object sender, RoutedEventArgs e)
        {
            if (_step == 5)
            {
                if (_launchAfter)
                {
                    string exe = ResolveAppExe(_installDir);
                    if (File.Exists(exe)) Process.Start(new ProcessStartInfo(exe) { WorkingDirectory = System.IO.Path.GetDirectoryName(exe), UseShellExecute = true });
                }
                Close();
                return;
            }
            _step++;
            RenderStep();
        }

        private async void StartInstallAsync()
        {
            try
            {
                await Task.Run(() =>
                {
                    Directory.CreateDirectory(_installDir);
                    double extractStart = 8.0;
                    double extractSpan = 88.0; // Extract cleanly 8% -> 96%, then DJ Smart Mix gets its own 0% -> 100% phase
                    if (!string.IsNullOrEmpty(_payloadZip) && File.Exists(_payloadZip))
                    {
                        Dispatcher.Invoke(() => { _progressBar.Value = extractStart; _progressText.Text = T("กำลังแตกไฟล์ Lyrisp...", "Extracting Lyrisp files..."); _progressSubText.Text = ""; });
                        AppendInstallLog(T("เริ่มแตกไฟล์ Lyrisp...", "Extracting Lyrisp archive..."));
                        string baseDir = System.IO.Path.GetFullPath(_installDir).TrimEnd('\\', '/') + System.IO.Path.DirectorySeparatorChar;
                        using (var archive = ZipFile.OpenRead(_payloadZip))
                        {
                            int total = Math.Max(1, archive.Entries.Count);
                            int done = 0;
                            foreach (var entry in archive.Entries)
                            {
                                if (_cancelRequested) return;
                                string destPath = System.IO.Path.GetFullPath(System.IO.Path.Combine(_installDir, entry.FullName));
                                if (!destPath.StartsWith(baseDir, StringComparison.OrdinalIgnoreCase)) continue;
                                if (string.IsNullOrEmpty(entry.Name))
                                {
                                    Directory.CreateDirectory(destPath);
                                }
                                else
                                {
                                    Directory.CreateDirectory(System.IO.Path.GetDirectoryName(destPath));
                                    entry.ExtractToFile(destPath, true);
                                }
                                done++;
                                if (done % 25 == 0 || done == total)
                                {
                                    double pct = extractStart + (done * extractSpan / total);
                                    int doneCopy = done;
                                    string entryName = entry.FullName;
                                    Dispatcher.Invoke(() =>
                                    {
                                        _progressBar.Value = pct;
                                        _progressSubText.Text = T("แตกไฟล์ ", "Extracted ") + doneCopy + " / " + total;
                                    });
                                    AppendInstallLog(T("แตกไฟล์: ", "Extract: ") + entryName);
                                }
                            }
                        }
                    }
                    else if (!string.IsNullOrEmpty(_payloadZip) && Directory.Exists(_payloadZip))
                    {
                        Dispatcher.Invoke(() => { _progressBar.Value = extractStart; _progressText.Text = T("กำลังคัดลอกไฟล์ Lyrisp...", "Copying Lyrisp files..."); _progressSubText.Text = ""; });
                        string[] files = Directory.GetFiles(_payloadZip, "*", SearchOption.AllDirectories);
                        int total = Math.Max(1, files.Length);
                        for (int i = 0; i < files.Length; i++)
                        {
                            if (_cancelRequested) return;
                            string rel = files[i].Substring(_payloadZip.Length).TrimStart('\\', '/');
                            string destPath = System.IO.Path.Combine(_installDir, rel);
                            Directory.CreateDirectory(System.IO.Path.GetDirectoryName(destPath));
                            File.Copy(files[i], destPath, true);
                            if (i % 25 == 0 || i == files.Length - 1)
                            {
                                double pct = extractStart + ((i + 1) * extractSpan / total);
                                int iCopy = i + 1;
                                Dispatcher.Invoke(() =>
                                {
                                    _progressBar.Value = pct;
                                    _progressSubText.Text = T("คัดลอกไฟล์ ", "Copied ") + iCopy + " / " + total;
                                });
                            }
                        }
                    }

                    string engineDir = System.IO.Path.Combine(_installDir, "pc-audio-engine");
                    Directory.CreateDirectory(engineDir);

                    bool deluxeInstalledOk = false;
                    if (_installDeluxe && !_cancelRequested)
                    {
                        deluxeInstalledOk = InstallDeluxeAiSync(engineDir);
                    }

                    if (_cancelRequested) return;

                    Dispatcher.Invoke(() => { _progressBar.Value = 97; _progressText.Text = T("กำลังบันทึกการตั้งค่าและสร้างทางลัด...", "Saving preferences & shortcuts..."); _progressSubText.Text = ""; });
                    File.WriteAllText(System.IO.Path.Combine(engineDir, "edition.json"),
                        "{\"edition\":\"" + ((_installDeluxe && deluxeInstalledOk) ? "deluxe" : "standard") + "\"}", new UTF8Encoding(false));
                    File.WriteAllText(System.IO.Path.Combine(engineDir, "app_lang.json"),
                        "{\"lang\":\"" + (_isThai ? "th" : "en") + "\"}", new UTF8Encoding(false));
                    File.WriteAllText(System.IO.Path.Combine(engineDir, "llm_consent.json"),
                        "{\"install_llm\":" + (_installLlm ? "true" : "false") + ",\"model\":\"gemma4:e2b\"}", new UTF8Encoding(false));

                    if (_createShortcut)
                    {
                        string exe = ResolveAppExe(_installDir);
                        string workDir = System.IO.Path.GetDirectoryName(exe);
                        string desktopLnk = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "Lyrisp.lnk");
                        CreateShortcut(desktopLnk, exe, workDir);
                        string startMenuLnk = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "Lyrisp.lnk");
                        CreateShortcut(startMenuLnk, exe, workDir);
                    }

                    string uninstallExe = System.IO.Path.Combine(_installDir, "Uninstall.exe");
                    try
                    {
                        string selfExe = Process.GetCurrentProcess().MainModule.FileName;
                        if (!string.IsNullOrEmpty(selfExe) && File.Exists(selfExe))
                        {
                            File.Copy(selfExe, uninstallExe, true);
                        }
                    }
                    catch { }

                    RegisterUninstall(uninstallExe);
                });

                _progressBar.Value = 100;
                _step = 5;
                RenderStep();
            }
            catch (Exception ex)
            {
                MessageBox.Show(ex.Message, "Lyrisp Setup Error", MessageBoxButton.OK, MessageBoxImage.Error);
                Close();
            }
        }

        private void KillActiveChild()
        {
            try
            {
                Process p = _activeChildProc;
                if (p != null && !p.HasExited)
                {
                    p.Kill();
                }
            }
            catch { }
        }

        private static long GetDirBytes(string path)
        {
            if (string.IsNullOrEmpty(path) || !Directory.Exists(path)) return 0L;
            long sum = 0L;
            try
            {
                foreach (string f in Directory.GetFiles(path, "*", SearchOption.AllDirectories))
                {
                    try { sum += new FileInfo(f).Length; } catch { }
                }
            }
            catch { }
            return sum;
        }

        private string FormatSpeed(double bytesPerSec)
        {
            if (bytesPerSec >= 1024.0 * 1024.0)
                return string.Format("{0:0.0} MB/s", bytesPerSec / (1024.0 * 1024.0));
            if (bytesPerSec >= 1024.0)
                return string.Format("{0:0} KB/s", bytesPerSec / 1024.0);
            return string.Format("{0:0} B/s", bytesPerSec);
        }

        private string FormatEta(double remainingSeconds)
        {
            if (remainingSeconds <= 0 || double.IsNaN(remainingSeconds) || double.IsInfinity(remainingSeconds))
                return T("กำลังคำนวณเวลา...", "Calculating ETA...");
            int totalSec = (int)Math.Ceiling(remainingSeconds);
            int mins = totalSec / 60;
            int secs = totalSec % 60;
            if (mins > 0)
                return T(string.Format("เหลืออีก ~{0} นาที {1:00} วินาที", mins, secs), string.Format("~{0}m {1:00}s left", mins, secs));
            return T(string.Format("เหลืออีก ~{0} วินาที", secs), string.Format("~{0}s left", secs));
        }

        private bool RunPipWithLiveProgress(
            string pyExe, string engineDir, string pipArgs, string dlCacheDir,
            double startPct, double endPct, double estimatedTotalMb,
            long baselineDownloadedBytes, string phaseTitleTh, string phaseTitleEn)
        {
            string currentPkg = "";
            bool installingPhase = false;
            var psi = new ProcessStartInfo(pyExe, pipArgs)
            {
                WorkingDirectory = engineDir,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            psi.EnvironmentVariables["PIP_CACHE_DIR"] = dlCacheDir;
            psi.EnvironmentVariables["TMP"] = dlCacheDir;
            psi.EnvironmentVariables["TEMP"] = dlCacheDir;
            psi.EnvironmentVariables["PYTHONUNBUFFERED"] = "1";

            using (var proc = Process.Start(psi))
            {
                _activeChildProc = proc;
                proc.OutputDataReceived += (s, ev) =>
                {
                    if (string.IsNullOrEmpty(ev.Data)) return;
                    string line = ev.Data.Trim();
                    if (line.StartsWith("Downloading ", StringComparison.OrdinalIgnoreCase))
                    {
                        string rest = line.Substring(12).Trim();
                        int sp = rest.IndexOf(' ');
                        if (sp > 0) rest = rest.Substring(0, sp);
                        int slash = rest.LastIndexOf('/');
                        if (slash >= 0 && slash + 1 < rest.Length) rest = rest.Substring(slash + 1);
                        currentPkg = rest;
                        installingPhase = false;
                        AppendInstallLog(T("กำลังโหลดลงเครื่อง: ", "Downloading: ") + rest);
                    }
                    else if (line.StartsWith("Installing collected packages", StringComparison.OrdinalIgnoreCase))
                    {
                        installingPhase = true;
                        AppendInstallLog(T("กำลังติดตั้งแพ็กเกจ DJ Smart Mix...", "Installing DJ Smart Mix packages..."));
                    }
                };
                proc.ErrorDataReceived += (s, ev) => { };
                proc.BeginOutputReadLine();
                proc.BeginErrorReadLine();

                var sw = Stopwatch.StartNew();
                long prevBytes = GetDirBytes(dlCacheDir);
                double prevTime = 0.0;
                double emaSpeed = 0.0;
                double estTotalBytes = estimatedTotalMb * 1024.0 * 1024.0;

                while (!proc.WaitForExit(350))
                {
                    if (_cancelRequested)
                    {
                        KillActiveChild();
                        return false;
                    }
                    double nowSec = sw.Elapsed.TotalSeconds;
                    long dirBytes = GetDirBytes(dlCacheDir);
                    long totalBytes = baselineDownloadedBytes + dirBytes;
                    double dt = nowSec - prevTime;
                    if (dt >= 0.35)
                    {
                        long delta = dirBytes - prevBytes;
                        if (delta < 0) delta = 0;
                        double instSpeed = delta / dt;
                        emaSpeed = emaSpeed <= 0.1 ? instSpeed : (emaSpeed * 0.65 + instSpeed * 0.35);
                        prevBytes = dirBytes;
                        prevTime = nowSec;
                    }

                    double dlMb = totalBytes / (1024.0 * 1024.0);
                    double ratio = Math.Min(0.96, totalBytes / Math.Max(1.0, estTotalBytes));
                    double pct = installingPhase
                        ? Math.Max(startPct + (endPct - startPct) * 0.88, endPct - 2.0)
                        : startPct + (endPct - startPct) * ratio;

                    string titleText = installingPhase
                        ? T("กำลังติดตั้งแพ็กเกจ Deluxe Audio AI...", "Installing Deluxe Audio AI packages...")
                        : (string.IsNullOrEmpty(currentPkg)
                            ? T(phaseTitleTh, phaseTitleEn)
                            : T(phaseTitleTh + " (" + currentPkg + ")", phaseTitleEn + " (" + currentPkg + ")"));

                    string subText;
                    if (installingPhase)
                    {
                        subText = T(string.Format("ดาวน์โหลดแล้ว {0:0} MB · กำลังแตกและติดตั้งแพ็กเกจ...", dlMb),
                                    string.Format("Downloaded {0:0} MB · Unpacking & installing...", dlMb));
                    }
                    else
                    {
                        double remBytes = Math.Max(0.0, estTotalBytes - totalBytes);
                        string etaStr = emaSpeed > 1024.0 ? FormatEta(remBytes / emaSpeed) : T("กำลังคำนวณเวลา...", "Calculating ETA...");
                        string spdStr = emaSpeed > 1.0 ? FormatSpeed(emaSpeed) : "0 KB/s";
                        subText = string.Format("{0:0} / {1:0} MB  ·  {2}  ·  {3}", dlMb, estimatedTotalMb, spdStr, etaStr);
                    }

                    Dispatcher.Invoke(() =>
                    {
                        _progressBar.Value = pct;
                        _progressText.Text = titleText;
                        _progressSubText.Text = subText;
                    });
                }

                _activeChildProc = null;
                return proc.ExitCode == 0;
            }
        }

        internal static bool DirHasContent(string path)
        {
            try
            {
                if (!Directory.Exists(path)) return false;
                using (var e = Directory.EnumerateFileSystemEntries(path).GetEnumerator())
                {
                    return e.MoveNext();
                }
            }
            catch { return false; }
        }

        private bool TryDownloadGitHubPack(string engineDir, string dlCacheDir)
        {
            string baseUrl = "https://github.com/spyXD/Lyrisp/releases/download/dj-smart-mix-v1";
            string siteDir = System.IO.Path.Combine(engineDir, "python", "Lib", "site-packages");
            var parts = new[]
            {
                new { Name = "dj-smart-mix-win-part1.zip", Target = siteDir, Start = 2.0, End = 35.0 },
                new { Name = "dj-smart-mix-win-part2.zip", Target = siteDir, Start = 35.0, End = 68.0 },
                new { Name = "dj-smart-mix-win-part3.zip", Target = engineDir, Start = 68.0, End = 96.0 }
            };
            const int maxRetries = 20;
            try
            {
                System.Net.ServicePointManager.SecurityProtocol = System.Net.SecurityProtocolType.Tls12;
                for (int idx = 0; idx < parts.Length; idx++)
                {
                    if (_cancelRequested) return false;
                    var part = parts[idx];
                    int pNum = idx + 1;
                    string doneMarker = System.IO.Path.Combine(dlCacheDir, part.Name + ".done");
                    if (File.Exists(doneMarker))
                    {
                        AppendInstallLog(T("ข้ามส่วนที่ " + pNum + "/3 (แตกไฟล์ไว้แล้ว): ", "Skipping part " + pNum + "/3 (already extracted): ") + part.Name);
                        continue;
                    }

                    string url = baseUrl + "/" + part.Name;
                    string zipPath = System.IO.Path.Combine(dlCacheDir, part.Name);
                    string partPath = zipPath + ".part";
                    double dlSpan = (part.End - part.Start) * 0.80;

                    if (!File.Exists(zipPath))
                    {
                        int attempt = 0;
                        while (true)
                        {
                            if (_cancelRequested) return false;
                            try
                            {
                                long existing = File.Exists(partPath) ? new FileInfo(partPath).Length : 0;
                                if (existing > 0)
                                    AppendInstallLog(T("กำลังโหลดต่อจากเดิม (", "Resuming download (") + (existing / 1048576L) + " MB): " + part.Name);
                                else
                                    AppendInstallLog(T("กำลังเชื่อมต่อแพ็กเกจเร็วจาก GitHub: ", "Connecting to GitHub release pack: ") + part.Name);

                                var req = (System.Net.HttpWebRequest)System.Net.WebRequest.Create(url);
                                req.AllowAutoRedirect = true;
                                req.Timeout = 25000;
                                req.ReadWriteTimeout = 45000;
                                if (existing > 0) req.AddRange(existing);

                                System.Net.HttpWebResponse resp;
                                try
                                {
                                    resp = (System.Net.HttpWebResponse)req.GetResponse();
                                }
                                catch (System.Net.WebException wex)
                                {
                                    var errResp = wex.Response as System.Net.HttpWebResponse;
                                    if (errResp != null && (int)errResp.StatusCode == 416)
                                    {
                                        string cr416 = errResp.Headers["Content-Range"] ?? "";
                                        errResp.Close();
                                        long expectedTotal = 0;
                                        int slashIdx = cr416.LastIndexOf('/');
                                        if (slashIdx >= 0) long.TryParse(cr416.Substring(slashIdx + 1), out expectedTotal);
                                        if (expectedTotal > 0 && existing == expectedTotal)
                                        {
                                            if (File.Exists(zipPath)) File.Delete(zipPath);
                                            File.Move(partPath, zipPath);
                                            break;
                                        }
                                        try { if (File.Exists(partPath)) File.Delete(partPath); } catch { }
                                        throw new Exception("HTTP 416 range mismatch, restarting part");
                                    }
                                    throw;
                                }

                                using (resp)
                                using (var stream = resp.GetResponseStream())
                                {
                                    bool isPartial = (resp.StatusCode == System.Net.HttpStatusCode.PartialContent && existing > 0);
                                    long totalBytes = 0;
                                    string cr = resp.Headers["Content-Range"] ?? "";
                                    int slash = cr.LastIndexOf('/');
                                    if (isPartial && slash >= 0 && long.TryParse(cr.Substring(slash + 1), out totalBytes))
                                    {
                                        // totalBytes parsed from Content-Range
                                    }
                                    else
                                    {
                                        long clen = resp.ContentLength;
                                        totalBytes = (isPartial && clen > 0) ? (existing + clen) : clen;
                                    }

                                    byte[] buf = new byte[262144];
                                    long downloaded = isPartial ? existing : 0;
                                    var sw = Stopwatch.StartNew();
                                    double prevT = 0.0;
                                    long prevB = downloaded;
                                    double emaSpeed = 0.0;
                                    var fmode = isPartial ? FileMode.Append : FileMode.Create;
                                    using (var fs = new FileStream(partPath, fmode, FileAccess.Write, FileShare.None))
                                    {
                                        int read;
                                        while ((read = stream.Read(buf, 0, buf.Length)) > 0)
                                        {
                                            if (_cancelRequested) return false;
                                            fs.Write(buf, 0, read);
                                            downloaded += read;
                                            double nowT = sw.Elapsed.TotalSeconds;
                                            double dt = nowT - prevT;
                                            if (dt >= 0.35)
                                            {
                                                double inst = (downloaded - prevB) / dt;
                                                emaSpeed = emaSpeed <= 0.1 ? inst : (emaSpeed * 0.65 + inst * 0.35);
                                                prevB = downloaded;
                                                prevT = nowT;
                                                double ratio = totalBytes > 0 ? Math.Min(1.0, (double)downloaded / totalBytes) : 0.5;
                                                double pct = part.Start + dlSpan * ratio;
                                                double remB = totalBytes > 0 ? Math.Max(0.0, totalBytes - downloaded) : 0.0;
                                                string etaStr = (totalBytes > 0 && emaSpeed > 1024.0) ? FormatEta(remB / emaSpeed) : T("กำลังคำนวณเวลา...", "Calculating ETA...");
                                                string spdStr = FormatSpeed(emaSpeed);
                                                string mbTxt = totalBytes > 0
                                                    ? string.Format("{0:0} / {1:0} MB  ·  {2}  ·  {3}", downloaded / 1048576.0, totalBytes / 1048576.0, spdStr, etaStr)
                                                    : string.Format("{0:0} MB  ·  {1}", downloaded / 1048576.0, spdStr);
                                                Dispatcher.Invoke(() =>
                                                {
                                                    _progressBar.Value = pct;
                                                    _progressText.Text = T("กำลังโหลด DJ Smart Mix (" + pNum + "/3)...", "Downloading DJ Smart Mix (" + pNum + "/3)...");
                                                    _progressSubText.Text = mbTxt;
                                                });
                                            }
                                        }
                                    }
                                    if (totalBytes > 0 && downloaded < totalBytes)
                                        throw new Exception("Incomplete stream (" + downloaded + "/" + totalBytes + " bytes)");
                                }
                                if (File.Exists(zipPath)) File.Delete(zipPath);
                                File.Move(partPath, zipPath);
                                break;
                            }
                            catch (Exception dlEx)
                            {
                                if (_cancelRequested) return false;
                                attempt++;
                                if (attempt > maxRetries)
                                    throw new Exception("Download failed after " + maxRetries + " retries: " + dlEx.Message);
                                int waitSec = Math.Min(15, 2 + attempt * 2);
                                AppendInstallLog(T("เน็ตสะดุด (", "Network interrupted (") + dlEx.Message + T(") — รอเชื่อมต่อใหม่ใน ", ") — retrying in ") + waitSec + "s (" + attempt + "/" + maxRetries + ")");
                                for (int rem = waitSec; rem > 0; rem--)
                                {
                                    if (_cancelRequested) return false;
                                    int remCopy = rem;
                                    int attCopy = attempt;
                                    Dispatcher.Invoke(() =>
                                    {
                                        _progressText.Text = T("เน็ตขาด — กำลังรอเชื่อมต่อใหม่ (" + pNum + "/3) ใน " + remCopy + " วิ...", "Connection lost — reconnecting (" + pNum + "/3) in " + remCopy + "s...");
                                        _progressSubText.Text = T("จะโหลดต่อจากไฟล์เดิมให้อัตโนมัติ (ครั้งที่ " + attCopy + "/" + maxRetries + ")", "Auto-resuming from partial file (retry " + attCopy + "/" + maxRetries + ")");
                                    });
                                    for (int step = 0; step < 5; step++)
                                    {
                                        if (_cancelRequested) return false;
                                        System.Threading.Thread.Sleep(200);
                                    }
                                }
                            }
                        }
                    }

                    Dispatcher.Invoke(() =>
                    {
                        _progressBar.Value = part.Start + dlSpan;
                        _progressText.Text = T("กำลังแตกไฟล์ DJ Smart Mix (" + pNum + "/3)...", "Extracting DJ Smart Mix (" + pNum + "/3)...");
                        _progressSubText.Text = T("โปรดรอสักครู่...", "Please wait...");
                    });
                    AppendInstallLog(T("กำลังแตกไฟล์: ", "Extracting: ") + part.Name);
                    Directory.CreateDirectory(part.Target);
                    using (var archive = ZipFile.OpenRead(zipPath))
                    {
                        foreach (var entry in archive.Entries)
                        {
                            if (_cancelRequested) return false;
                            string destPath = System.IO.Path.GetFullPath(System.IO.Path.Combine(part.Target, entry.FullName));
                            if (string.IsNullOrEmpty(entry.Name))
                            {
                                Directory.CreateDirectory(destPath);
                            }
                            else
                            {
                                Directory.CreateDirectory(System.IO.Path.GetDirectoryName(destPath));
                                entry.ExtractToFile(destPath, true);
                            }
                        }
                    }
                    File.WriteAllText(doneMarker, "ok");
                    try { File.Delete(zipPath); } catch { }
                }
                try { Directory.Delete(dlCacheDir, true); } catch { }
                return true;
            }
            catch (Exception ex)
            {
                AppendInstallLog(T("ยังไม่พบแพ็กเกจบน GitHub (" + ex.Message + ") — สลับไปโหลดผ่าน pip...", "GitHub pack unavailable (" + ex.Message + ") — falling back to pip..."));
                return false;
            }
        }

        private static void DetectHardwareBackend(out bool hasNvidia, out string hardwareSummary)
        {
            hasNvidia = false;
            var adapters = new System.Collections.Generic.List<string>();
            try
            {
                string sysDir = Environment.GetFolderPath(Environment.SpecialFolder.System);
                if (File.Exists(System.IO.Path.Combine(sysDir, "nvidia-smi.exe")))
                    hasNvidia = true;
                var psi = new ProcessStartInfo(
                    "powershell.exe",
                    "-NoProfile -Command \"Get-CimInstance Win32_VideoController | ForEach-Object { $_.Name }; Get-CimInstance Win32_PnPEntity -Filter \\\"Name LIKE '%NPU%' OR Name LIKE '%AI Boost%' OR Name LIKE '%Neural%'\\\" -ErrorAction SilentlyContinue | ForEach-Object { $_.Name }\"")
                {
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    CreateNoWindow = true
                };
                using (var p = Process.Start(psi))
                {
                    string outStr = p.StandardOutput.ReadToEnd();
                    p.WaitForExit(5000);
                    if (!string.IsNullOrEmpty(outStr))
                    {
                        foreach (string rawLine in outStr.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                        {
                            string line = rawLine.Trim();
                            if (line.Length == 0 || adapters.Contains(line)) continue;
                            adapters.Add(line);
                            if (line.IndexOf("nvidia", StringComparison.OrdinalIgnoreCase) >= 0)
                                hasNvidia = true;
                        }
                    }
                }
            }
            catch { }
            hardwareSummary = adapters.Count > 0 ? string.Join(" / ", adapters) : "Standard Display Adapter";
        }

        private bool InstallDeluxeAiSync(string engineDir)
        {
            string pyExe = System.IO.Path.Combine(engineDir, "python", "python.exe");
            if (!File.Exists(pyExe)) return false;

            string dlCacheDir = System.IO.Path.Combine(engineDir, "_dl_cache");
            try
            {
                // Preserve existing .part / .done files in dlCacheDir so interrupted downloads resume
                Directory.CreateDirectory(dlCacheDir);

                // Check if PyTorch + Demucs are already installed in this Python environment
                bool pipAlreadyInstalled = false;
                Dispatcher.Invoke(() =>
                {
                    _lblTitle.Text = T("กำลังโหลด DJ Smart Mix ลงเครื่อง", "Downloading DJ Smart Mix");
                    _lblSubtitle.Text = T(
                        "โปรดรอสักครู่ ระบบกำลังดาวน์โหลดและเตรียมโมเดล AI แยกเสียง 4 สเตมลงเครื่องของคุณ",
                        "Please wait while DJ Smart Mix AI stem models are downloaded to your PC.");
                    _progressBar.Value = 0.0;
                    _progressText.Text = T("กำลังตรวจสอบสภาพแวดล้อม DJ Smart Mix...", "Checking existing DJ Smart Mix environment...");
                    _progressSubText.Text = T("กำลังตรวจสอบ PyTorch และ Demucs ในเครื่อง...", "Checking for installed PyTorch & Demucs...");
                });
                AppendInstallLog(T("=== เริ่มขั้นตอนดาวน์โหลด DJ Smart Mix ===", "=== Starting DJ Smart Mix Download ==="));
                try
                {
                    var chkPsi = new ProcessStartInfo(pyExe, "-c \"import torch, demucs\"")
                    {
                        WorkingDirectory = engineDir,
                        UseShellExecute = false,
                        CreateNoWindow = true
                    };
                    using (var chkProc = Process.Start(chkPsi))
                    {
                        _activeChildProc = chkProc;
                        while (!chkProc.WaitForExit(200))
                        {
                            if (_cancelRequested) { KillActiveChild(); return false; }
                        }
                        _activeChildProc = null;
                        pipAlreadyInstalled = (chkProc.ExitCode == 0);
                    }
                }
                catch { pipAlreadyInstalled = false; }

                if (pipAlreadyInstalled)
                {
                    Dispatcher.Invoke(() =>
                    {
                        _progressBar.Value = 91.0;
                        _progressText.Text = T("พบ PyTorch และ Demucs ในเครื่องแล้ว — ข้ามการดาวน์โหลดแพ็กเกจ", "PyTorch & Demucs already installed — skipping package download");
                        _progressSubText.Text = T("กำลังตรวจสอบโมเดล AI...", "Checking AI model weights...");
                    });
                }
                else
                {
                    bool hasNvidia;
                    string hwSummary;
                    DetectHardwareBackend(out hasNvidia, out hwSummary);
                    string backendDescTh = hasNvidia
                        ? "NVIDIA CUDA (cu128) — ประมวลผล AI บนการ์ดจอแยก NVIDIA"
                        : "DirectML — ประมวลผล AI บนการ์ดจอ AMD / Intel หรือ NPU";
                    string backendDescEn = hasNvidia
                        ? "NVIDIA CUDA (cu128) — AI acceleration on your NVIDIA GPU"
                        : "DirectML — AI acceleration on your AMD / Intel GPU or NPU";
                    AppendInstallLog(T("ตรวจพบฮาร์ดแวร์: ", "Detected hardware: ") + hwSummary + " -> " + (hasNvidia ? "CUDA (cu128)" : "DirectML"));
                    Dispatcher.Invoke(() =>
                    {
                        MessageBox.Show(
                            T("ตรวจพบฮาร์ดแวร์ในเครื่อง:\n" + hwSummary + "\n\nระบบจะติดตั้งชุด AI: " + backendDescTh,
                              "Detected hardware on this PC:\n" + hwSummary + "\n\nInstalling AI backend: " + backendDescEn),
                            "Lyrisp Setup — Hardware Check",
                            MessageBoxButton.OK,
                            MessageBoxImage.Information);
                    });
                    if (hasNvidia)
                    {
                        bool fastOk = TryDownloadGitHubPack(engineDir, dlCacheDir);
                        if (!fastOk)
                        {
                            if (_cancelRequested) return false;
                            // Phase 1: Demucs v4 + CUE-DETR dependencies first (so PyPI cannot overwrite cu128 torch)
                            string reqPath = System.IO.Path.Combine(engineDir, "requirements.txt");
                            if (File.Exists(reqPath))
                            {
                                bool okReq = RunPipWithLiveProgress(
                                    pyExe, engineDir,
                                    "-m pip install --break-system-packages --no-warn-script-location -r \"" + reqPath + "\"",
                                    dlCacheDir, 0.0, 22.0, 1000.0, 0L,
                                    "กำลังโหลด DJ Smart Mix (Demucs v4 & CUE-DETR)", "Downloading DJ Smart Mix (Demucs v4 & CUE-DETR)");
                                if (!okReq || _cancelRequested) return false;
                            }

                            // Phase 2: PyTorch + torchaudio cu128 (--force-reinstall --no-deps guarantees CUDA build wins)
                            bool okTorch = RunPipWithLiveProgress(
                                pyExe, engineDir,
                                "-m pip install --break-system-packages --no-warn-script-location --force-reinstall --no-deps torch torchaudio --index-url https://download.pytorch.org/whl/cu128",
                                dlCacheDir, 22.0, 91.0, 3800.0, 0L,
                                "กำลังโหลด DJ Smart Mix (PyTorch CUDA)", "Downloading DJ Smart Mix (PyTorch CUDA)");
                            if (!okTorch || _cancelRequested) return false;
                        }
                        else
                        {
                            // Fast pack already contains models + site-packages!
                            Dispatcher.Invoke(() => { _progressBar.Value = 98.0; });
                            return true;
                        }
                    }
                    else
                    {
                        AppendInstallLog(T("ไม่พบการ์ดจอ NVIDIA — กำลังติดตั้ง DirectML สำหรับ AMD/Intel GPU & NPU...", "No NVIDIA GPU detected — installing DirectML for AMD/Intel GPU & NPU..."));
                        bool okDml = RunPipWithLiveProgress(
                            pyExe, engineDir,
                            "-m pip install --break-system-packages --no-warn-script-location torch-directml",
                            dlCacheDir, 0.0, 62.0, 1600.0, 0L,
                            "กำลังโหลด DJ Smart Mix (DirectML GPU/NPU)", "Downloading DJ Smart Mix (DirectML GPU/NPU)");
                        if (!okDml || _cancelRequested) return false;

                        long afterDmlBytes = GetDirBytes(dlCacheDir);
                        string reqPath = System.IO.Path.Combine(engineDir, "requirements.txt");
                        if (File.Exists(reqPath))
                        {
                            bool okReq = RunPipWithLiveProgress(
                                pyExe, engineDir,
                                "-m pip install --break-system-packages --no-warn-script-location -r \"" + reqPath + "\"",
                                dlCacheDir, 62.0, 91.0, 2200.0, afterDmlBytes,
                                "กำลังโหลด DJ Smart Mix (Demucs v4 & CUE-DETR)", "Downloading DJ Smart Mix (Demucs v4 & CUE-DETR)");
                            if (!okReq || _cancelRequested) return false;
                        }
                    }
                }

                // Phase 3: Pre-fetch Demucs & CUE-DETR model weights if bundle_models.py exists and not already cached
                string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
                string torchCheckpoints = System.IO.Path.Combine(userProfile, ".cache", "torch", "hub", "checkpoints");
                string hfHubCache = System.IO.Path.Combine(userProfile, ".cache", "huggingface", "hub");
                string engineModelsDir = System.IO.Path.Combine(engineDir, "models");
                bool modelsAlreadyCached = DirHasContent(torchCheckpoints) || DirHasContent(hfHubCache) || DirHasContent(engineModelsDir);

                if (modelsAlreadyCached)
                {
                    Dispatcher.Invoke(() =>
                    {
                        _progressBar.Value = 96.0;
                        _progressText.Text = T("พบโมเดล AI ในเครื่องแล้ว — ข้ามการดาวน์โหลดโมเดล", "AI model weights already cached — skipping model download");
                        _progressSubText.Text = T("พร้อมใช้งาน Deluxe Audio AI", "Deluxe Audio AI ready");
                    });
                }
                else
                {
                    string bundlePy = System.IO.Path.Combine(engineDir, "bundle_models.py");
                    if (File.Exists(bundlePy) && !_cancelRequested)
                    {
                        Dispatcher.Invoke(() =>
                        {
                            _progressBar.Value = 93.0;
                            _progressText.Text = T("กำลังดาวน์โหลดโมเดล Demucs & CUE-DETR...", "Downloading Demucs & CUE-DETR model weights...");
                            _progressSubText.Text = T("กำลังเตรียมโมเดล AI แยก 4 สเตม...", "Preparing 4-stem AI weights...");
                        });
                        try
                        {
                            var psi = new ProcessStartInfo(pyExe, "\"" + bundlePy + "\"")
                            {
                                WorkingDirectory = engineDir,
                                UseShellExecute = false,
                                CreateNoWindow = true
                            };
                            using (var p = Process.Start(psi))
                            {
                                _activeChildProc = p;
                                while (!p.WaitForExit(350))
                                {
                                    if (_cancelRequested) { KillActiveChild(); return false; }
                                }
                                _activeChildProc = null;
                            }
                        }
                        catch { }
                    }
                    Dispatcher.Invoke(() => { _progressBar.Value = 96.0; });
                }
                return true;
            }
            catch (Exception ex)
            {
                Dispatcher.Invoke(() =>
                {
                    MessageBox.Show(
                        T("ดาวน์โหลด Deluxe Audio AI ไม่สำเร็จ (" + ex.Message + ")\nระบบจะติดตั้งรุ่น Standard ให้ก่อน คุณสามารถกดอัปเกรดในหน้าตั้งค่าได้ภายหลัง",
                          "Deluxe Audio AI download failed (" + ex.Message + ").\nInstalling Standard edition instead; you can upgrade in Settings later."),
                        "Lyrisp Setup", MessageBoxButton.OK, MessageBoxImage.Warning);
                });
                return false;
            }
            finally
            {
                _activeChildProc = null;
                try { if (Directory.Exists(dlCacheDir)) Directory.Delete(dlCacheDir, true); } catch { }
            }
        }

        private static void CreateShortcut(string lnkPath, string targetPath, string workDir)
        {
            string tmpLnk = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "zennith_sc_" + Guid.NewGuid().ToString("N") + ".lnk");
            try
            {
                Type shellType = Type.GetTypeFromProgID("WScript.Shell");
                if (shellType == null) return;
                dynamic shell = Activator.CreateInstance(shellType);
                dynamic shortcut = shell.CreateShortcut(tmpLnk);
                shortcut.TargetPath = targetPath;
                shortcut.WorkingDirectory = workDir;
                shortcut.Save();
                string dir = System.IO.Path.GetDirectoryName(lnkPath);
                if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                File.Copy(tmpLnk, lnkPath, true);
            }
            catch
            {
                // Non-fatal if OneDrive/AV temporarily locks shortcut folder
            }
            finally
            {
                try { if (File.Exists(tmpLnk)) File.Delete(tmpLnk); } catch { }
            }
        }

        internal static string ResolveAppExe(string baseDir)
        {
            string nested = System.IO.Path.Combine(baseDir, "Lyrisp", "Lyrisp.exe");
            if (File.Exists(nested)) return nested;
            string flat = System.IO.Path.Combine(baseDir, "Lyrisp.exe");
            if (File.Exists(flat)) return flat;
            return nested;
        }

        private void RegisterUninstall(string uninstallExe)
        {
            using (var key = Registry.CurrentUser.CreateSubKey(@"Software\Microsoft\Windows\CurrentVersion\Uninstall\Lyrisp"))
            {
                if (key == null) return;
                string mainExe = ResolveAppExe(_installDir);
                key.SetValue("DisplayName", "Lyrisp");
                key.SetValue("DisplayVersion", "0.1");
                key.SetValue("Publisher", "Lyrisp Audio");
                key.SetValue("InstallLocation", _installDir);
                key.SetValue("DisplayIcon", mainExe);
                key.SetValue("UninstallString", "\"" + uninstallExe + "\" --uninstall \"" + _installDir + "\"");
                key.SetValue("NoModify", 1, RegistryValueKind.DWord);
                key.SetValue("NoRepair", 1, RegistryValueKind.DWord);
            }
        }

        private Button MakeChoicePill(string text, bool selected)
        {
            var b = new Button { Content = text, Width = 140, Height = 40, FontSize = 13, Cursor = Cursors.Hand };
            if (selected) StylePrimaryButton(b, 140, 40);
            else StyleSecondaryButton(b, 140, 40);
            return b;
        }

        private static Button MakeGhostButton(string text, double w, double h)
        {
            var b = new Button { Content = text };
            StyleSecondaryButton(b, w, h);
            return b;
        }

        private static void StylePrimaryButton(Button b, double w, double h)
        {
            b.Width = w; b.Height = h;
            b.Foreground = Brushes.White;
            b.FontWeight = FontWeights.SemiBold;
            b.BorderThickness = new Thickness(0);
            b.Cursor = Cursors.Hand;
            b.Background = new LinearGradientBrush(Color.FromRgb(14, 165, 233), Color.FromRgb(99, 102, 241), 45);
            b.Template = BuildRoundedTemplate(10);
        }

        private static void StyleSecondaryButton(Button b, double w, double h)
        {
            b.Width = w; b.Height = h;
            b.Foreground = new SolidColorBrush(Color.FromRgb(30, 41, 59));
            b.BorderThickness = new Thickness(1);
            b.BorderBrush = new SolidColorBrush(Color.FromArgb(140, 148, 163, 184));
            b.Background = new SolidColorBrush(Color.FromArgb(180, 255, 255, 255));
            b.Cursor = Cursors.Hand;
            b.Template = BuildRoundedTemplate(10);
        }

        private static ControlTemplate BuildRoundedTemplate(double radius)
        {
            var tpl = new ControlTemplate(typeof(Button));
            var border = new FrameworkElementFactory(typeof(Border));
            border.SetValue(Border.CornerRadiusProperty, new CornerRadius(radius));
            border.SetValue(Border.BackgroundProperty, new TemplateBindingExtension(Control.BackgroundProperty));
            border.SetValue(Border.BorderBrushProperty, new TemplateBindingExtension(Control.BorderBrushProperty));
            border.SetValue(Border.BorderThicknessProperty, new TemplateBindingExtension(Control.BorderThicknessProperty));
            var cp = new FrameworkElementFactory(typeof(ContentPresenter));
            cp.SetValue(ContentPresenter.HorizontalAlignmentProperty, HorizontalAlignment.Center);
            cp.SetValue(ContentPresenter.VerticalAlignmentProperty, VerticalAlignment.Center);
            border.AppendChild(cp);
            tpl.VisualTree = border;
            return tpl;
        }
    }

    internal static class Program
    {
        [STAThread]
        public static void Main(string[] args)
        {
            if (args.Length >= 2 && args[0] == "--uninstall")
            {
                RunUninstall(args[1]);
                return;
            }
            string edition = args.Length > 0 ? args[0] : "standard";
            string payloadZip = args.Length > 1 ? args[1] : "";
            var app = new Application();
            app.Run(new InstallerWindow(edition, payloadZip));
        }

        private static bool IsSafeInstallDir(string rawDir, out string fullTarget)
        {
            fullTarget = "";
            if (string.IsNullOrWhiteSpace(rawDir)) return false;
            try
            {
                fullTarget = System.IO.Path.GetFullPath(rawDir).TrimEnd('\\', '/');
            }
            catch
            {
                return false;
            }
            if (fullTarget.Length <= 3 || fullTarget.EndsWith(":")) return false;
            if (fullTarget.IndexOfAny(new[] { '"', '&', '|', '^', '<', '>', ';', '\r', '\n' }) >= 0) return false;
            if (!Directory.Exists(fullTarget)) return false;

            string[] forbidden =
            {
                Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
                Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
                Environment.GetFolderPath(Environment.SpecialFolder.Windows),
                Environment.GetFolderPath(Environment.SpecialFolder.System),
                Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
                Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs")
            };
            foreach (string f in forbidden)
            {
                if (string.IsNullOrWhiteSpace(f)) continue;
                string norm = System.IO.Path.GetFullPath(f).TrimEnd('\\', '/');
                if (string.Equals(fullTarget, norm, StringComparison.OrdinalIgnoreCase)) return false;
            }

            // Must genuinely contain Lyrisp binaries before deleting anything
            bool hasAppExe = File.Exists(System.IO.Path.Combine(fullTarget, "Lyrisp", "Lyrisp.exe")) ||
                             File.Exists(System.IO.Path.Combine(fullTarget, "Lyrisp.exe")) ||
                             File.Exists(System.IO.Path.Combine(fullTarget, "Zennith.exe"));
            bool hasEngine = File.Exists(System.IO.Path.Combine(fullTarget, "pc-audio-engine", "engine.py"));
            return hasAppExe || hasEngine;
        }

        private static void RunUninstall(string targetDir)
        {
            string fullTarget;
            if (!IsSafeInstallDir(targetDir, out fullTarget))
            {
                MessageBox.Show(
                    "ไม่พบโฟลเดอร์ติดตั้ง Lyrisp ที่ถูกต้อง จึงยกเลิกการลบเพื่อความปลอดภัย\n(Invalid or unsafe install directory; uninstall aborted.)",
                    "Lyrisp Uninstall",
                    MessageBoxButton.OK,
                    MessageBoxImage.Warning);
                return;
            }

            string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            string torchCache = System.IO.Path.Combine(userProfile, ".cache", "torch");
            string hfCache = System.IO.Path.Combine(userProfile, ".cache", "huggingface");
            string engineModels = System.IO.Path.Combine(fullTarget, "pc-audio-engine", "models");
            string embeddedPy = System.IO.Path.Combine(fullTarget, "pc-audio-engine", "python");
            bool hasAiCaches = InstallerWindow.DirHasContent(torchCache) || InstallerWindow.DirHasContent(hfCache) || InstallerWindow.DirHasContent(engineModels) || InstallerWindow.DirHasContent(embeddedPy);

            bool isThai = System.Globalization.CultureInfo.CurrentUICulture.TwoLetterISOLanguageName.Equals("th", StringComparison.OrdinalIgnoreCase);
            bool deleteAll = false;
            bool confirmed = false;

            bool isRunning = false;
            try
            {
                if (Process.GetProcessesByName("Lyrisp").Length > 0)
                {
                    isRunning = true;
                }
                else
                {
                    foreach (var pName in new[] { "pythonw", "python" })
                    {
                        foreach (var p in Process.GetProcessesByName(pName))
                        {
                            try
                            {
                                string path = p.MainModule != null ? p.MainModule.FileName : "";
                                if (!string.IsNullOrEmpty(path) && path.StartsWith(fullTarget + "\\", StringComparison.OrdinalIgnoreCase))
                                {
                                    isRunning = true;
                                    break;
                                }
                            }
                            catch { }
                        }
                        if (isRunning) break;
                    }
                }
            }
            catch { }

            if (isRunning)
            {
                MessageBox.Show(
                    isThai
                        ? "แอป Lyrisp กำลังเปิดใช้งานอยู่\nกรุณากดปิดโปรแกรม Lyrisp ให้เรียบร้อยก่อนทำการถอนการติดตั้งครับ"
                        : "Lyrisp is currently running.\nPlease close Lyrisp completely before uninstalling.",
                    "Lyrisp Uninstall",
                    MessageBoxButton.OK,
                    MessageBoxImage.Warning);
                return;
            }

            var dlg = new Window
            {
                Title = "Lyrisp Uninstall",
                Width = 480,
                Height = 310,
                WindowStartupLocation = WindowStartupLocation.CenterScreen,
                ResizeMode = ResizeMode.NoResize,
                Background = new SolidColorBrush(Color.FromRgb(24, 24, 32)),
                Foreground = Brushes.White
            };
            var root = new StackPanel { Margin = new Thickness(22) };
            root.Children.Add(new TextBlock
            {
                Text = isThai ? "ถอนการติดตั้ง Lyrisp" : "Uninstall Lyrisp",
                FontSize = 18,
                FontWeight = FontWeights.Bold,
                Foreground = Brushes.White,
                Margin = new Thickness(0, 0, 0, 6)
            });
            root.Children.Add(new TextBlock
            {
                Text = fullTarget,
                FontSize = 11.5,
                Foreground = new SolidColorBrush(Color.FromRgb(160, 160, 175)),
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(0, 0, 0, 14)
            });

            var rbAppOnly = new RadioButton
            {
                IsChecked = true,
                GroupName = "UninstallMode",
                Foreground = Brushes.White,
                FontSize = 13,
                Margin = new Thickness(0, 0, 0, 10),
                Content = isThai
                    ? "ลบเฉพาะตัวแอปเพลง Lyrisp (เก็บ Python, DJ Smart Mix และ LLM ไว้)"
                    : "Uninstall app only (keep Python, DJ Smart Mix & LLM caches)"
            };
            var rbDeleteAll = new RadioButton
            {
                IsChecked = false,
                GroupName = "UninstallMode",
                Foreground = new SolidColorBrush(Color.FromRgb(252, 165, 165)),
                FontSize = 13,
                Margin = new Thickness(0, 0, 0, 18),
                IsEnabled = hasAiCaches || Directory.Exists(fullTarget),
                Content = isThai
                    ? "ลบทั้งหมด (ตัวแอปเพลง + Python + โมเดล DJ Smart Mix ~3.8 GB)"
                    : "Delete all (App + Python + DJ Smart Mix AI models ~3.8 GB)"
            };
            root.Children.Add(rbAppOnly);
            root.Children.Add(rbDeleteAll);

            var btnRow = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
            var cancelBtn = new Button
            {
                Content = isThai ? "ยกเลิก" : "Cancel",
                Width = 96,
                Height = 34,
                Margin = new Thickness(0, 0, 10, 0),
                Background = new SolidColorBrush(Color.FromRgb(55, 55, 68)),
                Foreground = Brushes.White,
                BorderThickness = new Thickness(0)
            };
            cancelBtn.Click += (s, e) => { confirmed = false; dlg.Close(); };
            var uninstBtn = new Button
            {
                Content = isThai ? "ถอนการติดตั้ง" : "Uninstall",
                Width = 128,
                Height = 34,
                Background = new SolidColorBrush(Color.FromRgb(250, 36, 60)),
                Foreground = Brushes.White,
                FontWeight = FontWeights.Bold,
                BorderThickness = new Thickness(0)
            };
            uninstBtn.Click += (s, e) =>
            {
                deleteAll = (rbDeleteAll.IsChecked == true);
                confirmed = true;
                dlg.Close();
            };
            btnRow.Children.Add(cancelBtn);
            btnRow.Children.Add(uninstBtn);
            root.Children.Add(btnRow);
            dlg.Content = root;
            dlg.ShowDialog();
            if (!confirmed) return;
            bool removeAiModels = deleteAll;

            try
            {
                foreach (var p in Process.GetProcessesByName("Lyrisp"))
                {
                    try { p.Kill(); } catch { }
                }
                foreach (var p in Process.GetProcessesByName("python"))
                {
                    try
                    {
                        string path = p.MainModule != null ? p.MainModule.FileName : "";
                        if (!string.IsNullOrEmpty(path) && path.StartsWith(fullTarget + "\\", StringComparison.OrdinalIgnoreCase))
                        {
                            p.Kill();
                        }
                    }
                    catch { }
                }
            }
            catch { }

            try
            {
                string desktopLnk = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "Lyrisp.lnk");
                if (File.Exists(desktopLnk)) File.Delete(desktopLnk);
                string startLnk = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "Lyrisp.lnk");
                if (File.Exists(startLnk)) File.Delete(startLnk);
                Registry.CurrentUser.DeleteSubKeyTree(@"Software\Microsoft\Windows\CurrentVersion\Uninstall\Lyrisp", false);
            }
            catch { }

            if (removeAiModels)
            {
                try { if (Directory.Exists(torchCache)) Directory.Delete(torchCache, true); } catch { }
                try { if (Directory.Exists(hfCache)) Directory.Delete(hfCache, true); } catch { }
                try { if (Directory.Exists(engineModels)) Directory.Delete(engineModels, true); } catch { }
                Process.Start(new ProcessStartInfo("cmd.exe", "/c timeout /t 2 /nobreak >nul & rmdir /s /q \"" + fullTarget + "\"")
                {
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    WindowStyle = ProcessWindowStyle.Hidden
                });
            }
            else
            {
                // App-only uninstall: remove app binaries/launcher/scripts, preserve pc-audio-engine\python & AI model caches!
                string appBinDir = System.IO.Path.Combine(fullTarget, "Lyrisp");
                string launcherBat = System.IO.Path.Combine(fullTarget, "run_lyrisp_pc.bat");
                string cmdCleanup = "/c timeout /t 2 /nobreak >nul & rmdir /s /q \"" + appBinDir + "\" & del /f /q \"" + launcherBat + "\"";
                Process.Start(new ProcessStartInfo("cmd.exe", cmdCleanup)
                {
                    CreateNoWindow = true,
                    UseShellExecute = false,
                    WindowStyle = ProcessWindowStyle.Hidden
                });
            }
            MessageBox.Show("ถอนการติดตั้ง Lyrisp เรียบร้อยแล้ว (Lyrisp uninstalled).", "Lyrisp Uninstall", MessageBoxButton.OK, MessageBoxImage.Information);
        }
    }
}
