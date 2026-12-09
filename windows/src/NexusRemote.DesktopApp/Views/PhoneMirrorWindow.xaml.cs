using System.IO;
using System.Windows;
using System.Windows.Media.Imaging;

namespace NexusRemote.DesktopApp.Views;

public partial class PhoneMirrorWindow : Window
{
    public PhoneMirrorWindow()
    {
        InitializeComponent();
    }

    public void UpdateFrame(string deviceName, int width, int height, byte[] jpegBytes)
    {
        try
        {
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.StreamSource = new MemoryStream(jpegBytes);
            bmp.EndInit();
            bmp.Freeze();

            FrameImage.Source = bmp;
            StatusHeader.Text = $"Mirroring: {deviceName}";
            ResLabel.Text = $"{width} × {height}";
        }
        catch
        {
            // Skip malformed frame
        }
    }
}
