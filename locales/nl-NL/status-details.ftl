### App interface.

status-songs = { $count ->
    [one] { $count } nummer
   *[other] { $count } nummers
}
status-episodes = { $count ->
    [one] { $count } aflevering
   *[other] { $count } afleveringen
}
