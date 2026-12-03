### App interface.

status-songs = { $count } Titel
status-episodes = { $count ->
    [one] { $count } Folge
   *[other] { $count } Folgen
}
