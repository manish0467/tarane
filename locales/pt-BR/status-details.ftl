### App interface.

status-songs = { $count ->
    [one] { $count } faixa
   *[other] { $count } faixas
}
status-episodes = { $count ->
    [one] { $count } episódio
   *[other] { $count } episódios
}
