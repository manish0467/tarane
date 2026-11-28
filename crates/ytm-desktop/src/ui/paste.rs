use crate::link::{Link, parse};

/// The first link pasted among `events`.
pub fn pasted(events: &[egui::Event]) -> Option<Link> {
    events.iter().find_map(|e| if let egui::Event::Paste(text) = e { parse(text) } else { None })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_link_among_what_was_pasted() {
        let paste = |t: &str| egui::Event::Paste(t.into());
        assert_eq!(pasted(&[paste("some words"), egui::Event::Copy, paste("see youtu.be/lYBUbBu4W08")]), Some(Link::Song { id: "lYBUbBu4W08".into(), list: None }));
        assert_eq!(pasted(&[paste("some words"), egui::Event::Text("youtu.be/lYBUbBu4W08".into())]), None);
        assert_eq!(parse("listen to this: https://youtu.be/lYBUbBu4W08!"), Some(Link::Song { id: "lYBUbBu4W08".into(), list: None }));
    }
}
