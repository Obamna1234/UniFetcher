using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Nickvision.Desktop.Globalization;
using Nickvision.Desktop.Keyring;
using Nickvision.Parabolic.Shared.Controllers;
using Nickvision.Parabolic.WinUI.Helpers;
using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;

namespace Nickvision.Parabolic.WinUI.Views;

public sealed partial class KeyringDialog : ContentDialog
{
    private enum Pages
    {
        None = 0,
        NoneSearch,
        Keyring,
        Editor,
        ConfirmDelete
    }

    private enum Mode
    {
        List = 0,
        Add,
        Edit,
        Delete
    }

    private readonly KeyringViewController _controller;
    private readonly ITranslationService _translationService;
    private List<BindableCredentialSelectionItem> _credentials;
    private Mode _mode;
    private Credential? _selectedCredential;

    public KeyringDialog(KeyringViewController controller, ITranslationService translationService)
    {
        InitializeComponent();
        _controller = controller;
        _translationService = translationService;
        _credentials = [];
        _mode = Mode.List;
        _selectedCredential = null;
        Title = _translationService._("Keyring");
        LblExplanation.Text = _translationService._("Optional. Saves usernames and passwords for sites where yt-dlp can sign in (choose one under \"Use Authentication\" when adding a download). You never need it for YouTube or public videos, and UniFetcher never types these into websites.");
        SearchBox.PlaceholderText = _translationService._("Search...");
        BtnAdd.Label = _translationService._("Add");
        StatusNone.Title = _translationService._("No Credentials");
        StatusNone.Description = _translationService._("There are no credentials in your keyring");
        StatusNoneSearch.Title = _translationService._("No Credentials");
        StatusNoneSearch.Description = _translationService._("There are no credentials found with the current filters");
        TxtName.Header = _translationService._("Name");
        TxtName.PlaceholderText = _translationService._("Enter name here");
        TxtUrl.Header = _translationService._("URL");
        TxtUrl.PlaceholderText = _translationService._("Enter url here");
        TxtUsername.Header = _translationService._("Username");
        TxtUsername.PlaceholderText = _translationService._("Enter username here");
        TxtPassword.Header = _translationService._("Password");
        TxtPassword.PlaceholderText = _translationService._("Enter password here");
        LblConfirmDelete.Text = _translationService._("Are you sure you want to delete this credential? This action is irreversible");
        ShowMode(Mode.List);
    }

    /// <summary>Switches between the list, the add/edit form and the delete question, all inside this one window.</summary>
    private void ShowMode(Mode mode)
    {
        _mode = mode;
        var list = mode == Mode.List;
        SearchBox.Visibility = list ? Visibility.Visible : Visibility.Collapsed;
        BarCommands.Visibility = list ? Visibility.Visible : Visibility.Collapsed;
        LblEditorError.Visibility = Visibility.Collapsed;
        switch (mode)
        {
            case Mode.List:
                Title = _translationService._("Keyring");
                PrimaryButtonText = _translationService._("Close");
                SecondaryButtonText = string.Empty;
                UpdateListPage();
                break;
            case Mode.Add:
            case Mode.Edit:
                Title = mode == Mode.Add ? _translationService._("Add Credential") : _translationService._("Edit Credential");
                PrimaryButtonText = mode == Mode.Add ? _translationService._("Add") : _translationService._("Update");
                SecondaryButtonText = _translationService._("Back");
                TxtName.IsReadOnly = mode == Mode.Edit;
                TxtName.Text = _selectedCredential?.Name ?? string.Empty;
                TxtUrl.Text = _selectedCredential?.Url.ToString() ?? string.Empty;
                TxtUsername.Text = _selectedCredential?.Username ?? string.Empty;
                TxtPassword.Password = _selectedCredential?.Password ?? string.Empty;
                ViewStack.SelectedIndex = (int)Pages.Editor;
                break;
            case Mode.Delete:
                Title = _translationService._("Delete Credential?");
                PrimaryButtonText = _translationService._("Delete");
                SecondaryButtonText = _translationService._("Back");
                ViewStack.SelectedIndex = (int)Pages.ConfirmDelete;
                break;
        }
    }

    private void UpdateListPage()
    {
        if (string.IsNullOrEmpty(SearchBox.Text))
        {
            ListCredentials.ItemsSource = _credentials;
            ViewStack.SelectedIndex = _credentials.Count == 0 ? (int)Pages.None : (int)Pages.Keyring;
            return;
        }
        var search = SearchBox.Text.ToLower();
        var filtered = _credentials.Where(x => x.Label.ToLower().Contains(search) || x.Value.Username.ToLower().Contains(search) || x.Value.Url.ToString().ToLower().Contains(search)).ToList();
        ListCredentials.ItemsSource = filtered;
        ViewStack.SelectedIndex = filtered.Count > 0 ? (int)Pages.Keyring : (int)Pages.NoneSearch;
    }

    private async Task ReloadAsync()
    {
        _credentials = (await _controller.GetAllAsync()).ToBindableCredentialSelectionItems().ToList();
        UpdateListPage();
    }

    private async void Dialog_Loaded(object sender, RoutedEventArgs e)
    {
        SearchBox.Text = string.Empty;
        ShowMode(Mode.List);
        await ReloadAsync();
    }

    private async void Dialog_PrimaryButtonClick(ContentDialog sender, ContentDialogButtonClickEventArgs args)
    {
        if (_mode == Mode.List)
        {
            return; // Close
        }
        args.Cancel = true; // stay open and go back to the list
        var deferral = args.GetDeferral();
        try
        {
            if (_mode is Mode.Add or Mode.Edit)
            {
                var error = _mode == Mode.Add
                    ? await _controller.AddAsync(TxtName.Text, TxtUrl.Text, TxtUsername.Text, TxtPassword.Password)
                    : await _controller.UpdateAsync(TxtName.Text, TxtUrl.Text, TxtUsername.Text, TxtPassword.Password);
                if (error is not null)
                {
                    LblEditorError.Text = error;
                    LblEditorError.Visibility = Visibility.Visible;
                    return;
                }
            }
            else if (_mode == Mode.Delete && _selectedCredential is not null)
            {
                await _controller.RemoveAsync(_selectedCredential);
            }
            _selectedCredential = null;
            ShowMode(Mode.List);
            await ReloadAsync();
        }
        finally
        {
            deferral.Complete();
        }
    }

    private void Dialog_SecondaryButtonClick(ContentDialog sender, ContentDialogButtonClickEventArgs args)
    {
        // Back: return to the list instead of closing
        args.Cancel = true;
        _selectedCredential = null;
        ShowMode(Mode.List);
    }

    private void SearchBox_TextChanged(AutoSuggestBox sender, AutoSuggestBoxTextChangedEventArgs args)
    {
        if (args.Reason == AutoSuggestionBoxTextChangeReason.UserInput)
        {
            UpdateListPage();
        }
    }

    private void Add(object sender, RoutedEventArgs e)
    {
        _selectedCredential = null;
        ShowMode(Mode.Add);
    }

    private void Edit(object sender, RoutedEventArgs e)
    {
        _selectedCredential = ((sender as Button)!.Tag as Credential)!;
        ShowMode(Mode.Edit);
    }

    private void Remove(object sender, RoutedEventArgs e)
    {
        _selectedCredential = ((sender as Button)!.Tag as Credential)!;
        ShowMode(Mode.Delete);
    }
}
