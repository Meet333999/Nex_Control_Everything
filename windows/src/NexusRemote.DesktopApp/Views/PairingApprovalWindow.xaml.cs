using System.Windows;
using NexusRemote.Core;
using NexusRemote.Security;

namespace NexusRemote.DesktopApp.Views;

public partial class PairingApprovalWindow : Window
{
    public DevicePermissions GrantedPermissions { get; private set; } = DevicePermissions.AllEnabled;

    public PairingApprovalWindow(PairingApprovalRequest req)
    {
        InitializeComponent();
        DeviceNameText.Text = req.DeviceName;
        DeviceIdText.Text = $"Device ID: {req.DeviceId}";
    }

    private void OnApproveClick(object sender, RoutedEventArgs e)
    {
        GrantedPermissions = new DevicePermissions
        {
            AllowMouse = ChkMouse.IsChecked == true,
            AllowKeyboard = ChkKeyboard.IsChecked == true,
            AllowScreenView = ChkScreen.IsChecked == true,
            AllowPhoneMirror = ChkPhoneMirror.IsChecked == true,
            AllowFileBrowse = ChkFileBrowse.IsChecked == true,
            AllowFileTransfer = ChkFileTransfer.IsChecked == true,
            AllowMediaControl = ChkMedia.IsChecked == true,
            AllowGamepad = ChkGamepad.IsChecked == true
        };
        DialogResult = true;
        Close();
    }

    private void OnDeclineClick(object sender, RoutedEventArgs e)
    {
        DialogResult = false;
        Close();
    }
}
