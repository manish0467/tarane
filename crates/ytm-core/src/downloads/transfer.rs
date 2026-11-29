use anyhow::{Context, anyhow, ensure};
use std::fs::File;
use std::io::{BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::time::Duration;
use tokio::io::AsyncWriteExt;

use crate::{hls_audio, innertube, model::Track, stream_resolve::AudioSource};

#[derive(Debug)]
pub struct IncompleteAudio;

impl std::fmt::Display for IncompleteAudio {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("incomplete audio stream")
    }
}

impl std::error::Error for IncompleteAudio {}

struct Temporary(PathBuf);

impl Drop for Temporary {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

pub async fn fetch(
    http: &reqwest::Client,
    source: AudioSource,
    track: &Track,
    destination: &Path,
    progress: impl Fn(u64, Option<u64>),
) -> anyhow::Result<()> {
    let temp = Temporary(destination.with_extension(format!("{}.part", uuid::Uuid::new_v4())));
    progress(0, None);
    match source {
        AudioSource::Progressive { stream, user_agent } if !stream.opus => {
            progressive(http, stream, user_agent, &temp.0, &progress).await?;
            // Match the desktop's audio brand for standalone files.
            let mut file = std::fs::OpenOptions::new()
                .read(true)
                .write(true)
                .open(&temp.0)?;
            let mut header = [0; 12];
            file.read_exact(&mut header)?;
            ensure!(
                &header[4..8] == b"ftyp",
                "download is not an MP4 audio file"
            );
            if &header[8..12] == b"dash" {
                file.seek(SeekFrom::Start(8))?;
                file.write_all(b"M4A ")?;
            }
        }
        AudioSource::Hls(stream) => hls(http, stream, &temp.0, &progress).await?,
        _ => anyhow::bail!("the source cannot be saved as tagged AAC"),
    }
    let cover = match crate::model::pick(&track.thumbs, 500) {
        Some(url) => cover(http, url).await.ok(),
        None => None,
    };
    super::tag(&temp.0, track, cover).context("tagging the download")?;
    // Windows refuses to flush a file opened read-only.
    std::fs::OpenOptions::new().write(true).open(&temp.0)?.sync_all()?;
    std::fs::rename(&temp.0, destination)?;
    Ok(())
}

async fn get(http: &reqwest::Client, url: &str, ua: &str) -> reqwest::Result<reqwest::Response> {
    http.get(url)
        .header(reqwest::header::USER_AGENT, ua)
        .timeout(Duration::from_secs(120))
        .send()
        .await?
        .error_for_status()
        .map_err(reqwest::Error::without_url)
}

async fn progressive(
    http: &reqwest::Client,
    stream: innertube::Stream,
    ua: &str,
    path: &Path,
    progress: &impl Fn(u64, Option<u64>),
) -> anyhow::Result<()> {
    let mut response = get(http, &stream.url, ua)
        .await
        .map_err(reqwest::Error::without_url)?;
    let total = (stream.size > 0)
        .then_some(stream.size)
        .or(response.content_length());
    let mut file = tokio::fs::File::from_std(File::create(path)?);
    let mut received = 0;
    while let Some(bytes) = response
        .chunk()
        .await
        .map_err(reqwest::Error::without_url)?
    {
        file.write_all(&bytes).await?;
        received += bytes.len() as u64;
        progress(received, total);
    }
    file.flush().await?;
    if total.is_some_and(|size| size != received) {
        return Err(IncompleteAudio.into());
    }
    Ok(())
}

async fn cover(http: &reqwest::Client, url: &str) -> anyhow::Result<Vec<u8>> {
    ensure!(url.starts_with("https://"), "cover URL is not HTTPS");
    let mut response = http
        .get(url)
        .timeout(Duration::from_secs(12))
        .send()
        .await?
        .error_for_status()?;
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await? {
        ensure!(
            bytes.len() + chunk.len() <= 8 * 1024 * 1024,
            "cover exceeds 8 MiB"
        );
        bytes.extend_from_slice(&chunk);
    }
    Ok(bytes)
}

async fn hls(
    http: &reqwest::Client,
    stream: innertube::HlsStream,
    path: &Path,
    progress: &impl Fn(u64, Option<u64>),
) -> anyhow::Result<()> {
    let mut mux = AacMux::new(BufWriter::new(File::create(path)?))?;
    let total = Some(stream.segments.len() as u64);
    for (index, (_, url)) in stream.segments.into_iter().enumerate() {
        let audio = get(http, &url, innertube::UA)
            .await
            .map_err(reqwest::Error::without_url)?
            .bytes()
            .await
            .map_err(reqwest::Error::without_url)?;
        mux.segment(audio)?;
        progress(index as u64 + 1, total);
    }
    mux.finish()?;
    fix_aac_descriptor(path)
}

// mp4 0.14 writes one SLConfig payload byte while declaring zero. The bad
// descriptor length makes stricter readers walk past the end of the esds atom.
fn fix_aac_descriptor(path: &Path) -> anyhow::Result<()> {
    let mut file = std::fs::OpenOptions::new()
        .read(true)
        .write(true)
        .open(path)?;
    let end = file.metadata()?.len();
    while file.stream_position()? < end {
        let start = file.stream_position()?;
        let mut header = [0; 8];
        file.read_exact(&mut header)?;
        let size = u64::from(u32::from_be_bytes(header[..4].try_into()?));
        ensure!(size >= 8 && size <= end - start, "invalid muxed MP4 atom");
        if &header[4..] != b"moov" {
            file.seek(SeekFrom::Start(start + size))?;
            continue;
        }
        ensure!(size <= 32 * 1024 * 1024, "oversized MP4 metadata");
        let mut movie = vec![0; (size - 8) as usize];
        file.read_exact(&mut movie)?;
        let mut offset = 0;
        let mut atoms = movie.as_slice();
        for (name, skip) in [
            (b"trak", 0),
            (b"mdia", 0),
            (b"minf", 0),
            (b"stbl", 0),
            (b"stsd", 8),
            (b"mp4a", 28),
            (b"esds", 0),
        ] {
            let mut found = None;
            while let Some(head) = atoms.get(..8) {
                let len = u32::from_be_bytes(head[..4].try_into()?) as usize;
                ensure!(len >= 8 && len <= atoms.len(), "invalid muxed MP4 metadata");
                if &head[4..] == name {
                    let body = atoms.get(8 + skip..len).context("short muxed MP4 atom")?;
                    offset += 8 + skip;
                    found = Some(body);
                    break;
                }
                atoms = &atoms[len..];
                offset += len;
            }
            atoms = found.context("missing muxed MP4 atom")?;
        }
        if atoms.ends_with(&[0x06, 0x00, 0x00]) {
            file.seek(SeekFrom::Start(
                start + 8 + (offset + atoms.len() - 2) as u64,
            ))?;
            file.write_all(&[1])?;
        }
        return Ok(());
    }
    anyhow::bail!("missing muxed MP4 metadata")
}

struct AacMux<W: Write + Seek> {
    mp4: mp4::Mp4Writer<W>,
    format: Option<mp4::AacConfig>,
    time: u64,
}

impl<W: Write + Seek> AacMux<W> {
    fn new(writer: W) -> anyhow::Result<Self> {
        let brand = "M4A ".parse()?;
        let mp4 = mp4::Mp4Writer::write_start(
            writer,
            &mp4::Mp4Config {
                major_brand: brand,
                minor_version: 0,
                compatible_brands: vec![brand, "isom".parse()?],
                timescale: 1000,
            },
        )?;
        Ok(Self {
            mp4,
            format: None,
            time: 0,
        })
    }

    fn segment(&mut self, mut audio: bytes::Bytes) -> anyhow::Result<()> {
        if audio.first() == Some(&0x47) {
            audio = hls_audio::unpack_audio(&audio)?;
        }
        if audio.starts_with(b"ID3") {
            let header = audio.get(..10).context("short HLS timestamp header")?;
            let size = header[6..10]
                .iter()
                .fold(0, |n, &b| (n << 7) | (b & 0x7f) as usize);
            let end = 10 + size + if header[5] & 0x10 != 0 { 10 } else { 0 };
            ensure!(end < audio.len(), "empty packed AAC segment");
            audio = audio.slice(end..);
        }
        let mut offset = 0;
        while offset < audio.len() {
            let frame =
                hls_audio::adts_at(&audio, offset).ok_or_else(|| anyhow!("invalid AAC frame"))?;
            let format = mp4::AacConfig {
                profile: mp4::AudioObjectType::try_from((audio[offset + 2] >> 6) + 1)?,
                freq_index: mp4::SampleFreqIndex::try_from((audio[offset + 2] >> 2) & 15)?,
                chan_conf: mp4::ChannelConfig::try_from(frame.channels as u8)?,
                bitrate: 0,
            };
            if let Some(previous) = &self.format {
                ensure!(previous == &format, "HLS AAC format changed");
            } else {
                let mut config = mp4::TrackConfig::from(format.clone());
                config.timescale = frame.rate;
                self.mp4.add_track(&config)?;
                self.format = Some(format);
            }
            self.mp4.write_sample(
                1,
                &mp4::Mp4Sample {
                    start_time: self.time,
                    duration: 1024,
                    rendering_offset: 0,
                    is_sync: true,
                    bytes: audio.slice(frame.payload),
                },
            )?;
            self.time += 1024;
            offset = frame.next;
        }
        Ok(())
    }

    fn finish(mut self) -> anyhow::Result<()> {
        ensure!(self.time > 0, "empty HLS audio");
        self.mp4.write_end()?;
        self.mp4.into_writer().flush()?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recorded_hls_audio_muxes_and_accepts_download_tags() {
        let path = std::env::temp_dir().join(format!("ytm-{}.m4a", uuid::Uuid::new_v4()));
        let temp = Temporary(path);
        let mut mux = AacMux::new(File::create(&temp.0).unwrap()).unwrap();
        mux.segment(bytes::Bytes::from_static(include_bytes!(
            "../hls_audio/testdata/aac.ts"
        )))
        .unwrap();
        mux.finish().unwrap();
        fix_aac_descriptor(&temp.0).unwrap();
        let track = Track {
            title: "A song".into(),
            artists: vec![crate::model::Link {
                name: "An artist".into(),
                id: None,
            }],
            ..Default::default()
        };
        super::super::tag(&temp.0, &track, None).unwrap();
        let read = super::super::from_tags("test", &temp.0);
        assert_eq!(read.title, track.title);
        assert_eq!(read.artist_line(), track.artist_line());
    }
}
