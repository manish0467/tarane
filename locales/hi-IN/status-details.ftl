### App interface.

status-songs = { $count ->
    [one] { $count } गाना
   *[other] { $count } गाने
}
status-episodes = { $count } एपिसोड
