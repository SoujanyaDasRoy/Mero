using Mero.Core.Data;

namespace Mero.Core.Music;

public enum SearchResultType { Song, Album, Artist, Playlist }

/// <summary>One row of any list: a song, album, artist or playlist, with the id its page opens with.</summary>
public sealed record SearchItem(SearchResultType Type, string Id, string Title, string Subtitle, string? ThumbnailUrl, Song? Song = null);

public sealed record Shelf(string Title, IReadOnlyList<SearchItem> Items);

public sealed record Suggestions(IReadOnlyList<string> Queries);

public sealed record ArtistPage(string Id, string Name, string? Description, string? Subscribers, string? ThumbnailUrl, IReadOnlyList<Song> TopSongs, IReadOnlyList<Shelf> Shelves);

/// <summary>An album or a playlist: a header and its songs in order.</summary>
public sealed record CollectionPage(string Id, string Title, string Subtitle, string? ThumbnailUrl, IReadOnlyList<Song> Songs);

public sealed record RadioPage(IReadOnlyList<Song> Songs, string? Continuation);

public sealed record HomePage(IReadOnlyList<Shelf> Shelves);
