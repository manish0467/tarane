### App interface.

status-songs = { $count ->
    [one] { $count } canción
   *[other] { $count } canciones
}
status-episodes = { $count ->
    [one] { $count } episodio
   *[other] { $count } episodios
}
