### App interface.

status-songs = { $count ->
    [one] { $count } трек
    [few] { $count } трека
    [many] { $count } треков
   *[other] { $count } трека
}
status-episodes = { $count ->
    [one] { $count } выпуск
    [few] { $count } выпуска
    [many] { $count } выпусков
   *[other] { $count } выпуска
}
