namespace Mero.App;

/// <summary>Friends, what they are playing, Listen Along. Filled in with the friends client.</summary>
public sealed class FriendsPage : ScrollPage
{
    public FriendsPage() => Body.Children.Add(Ui.Header("Friends"));
}
