### App interface.

status-songs = { $count ->
    [one] { $count } brano
   *[other] { $count } brani
}
status-episodes = { $count ->
    [one] { $count } episodio
   *[other] { $count } episodi
}
