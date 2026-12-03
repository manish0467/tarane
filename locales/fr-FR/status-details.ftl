### App interface.

status-songs = { $count ->
    [one] { $count } titre
   *[other] { $count } titres
}
status-episodes = { $count ->
    [one] { $count } épisode
   *[other] { $count } épisodes
}
