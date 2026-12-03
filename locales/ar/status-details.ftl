### App interface.

status-songs = { $count ->
    [zero] { $count } أغنية
    [one] أغنية واحدة
    [two] أغنيتان
    [few] { $count } أغانٍ
    [many] { $count } أغنية
   *[other] { $count } أغنية
}
status-episodes = { $count ->
    [zero] { $count } حلقة
    [one] حلقة واحدة
    [two] حلقتان
    [few] { $count } حلقات
    [many] { $count } حلقة
   *[other] { $count } حلقة
}
