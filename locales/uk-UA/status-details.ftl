### App interface.

status-songs = { $count ->
    [one] { $count } трек
    [few] { $count } треки
    [many] { $count } треків
   *[other] { $count } треку
}
status-episodes = { $count ->
    [one] { $count } випуск
    [few] { $count } випуски
    [many] { $count } випусків
   *[other] { $count } випуску
}
