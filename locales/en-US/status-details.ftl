### App interface.

status-songs = { $count ->
    [one] { $count } song
   *[other] { $count } songs
}
status-episodes = { $count ->
    [one] { $count } episode
   *[other] { $count } episodes
}
