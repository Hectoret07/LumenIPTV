use egui::{Color32, CornerRadius, Painter, Pos2, Rect, Stroke, Vec2};
use std::f32::consts::TAU;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Icon {
    Tv,
    StarFilled,
    StarOutline,
    Clock,
    Plus,
    Folder,
    Settings,
    Sidebar,
    Refresh,
    Search,
    Close,
    Play,
    Pause,
    Stop,
    Prev,
    Next,
    VolumeHigh,
    VolumeMuted,
    AudioTracks,
    Subtitles,
    AspectRatio,
    FullscreenEnter,
    FullscreenExit,
    LumenLogo,
}

/// Draws crisp anti-aliased vector icons directly via `egui::Painter`
/// (zero dependency on uneven OS symbol fonts).
pub fn paint_icon(painter: &Painter, rect: Rect, icon: Icon, color: Color32) {
    let c = rect.center();
    let s = rect.width().min(rect.height());
    let stroke = Stroke::new((s * 0.105).max(1.4_f32), color);
    let thin = Stroke::new((s * 0.085).max(1.2_f32), color);

    match icon {
        Icon::Play => {
            let r = s * 0.36;
            let pts = vec![
                Pos2::new(c.x - r * 0.65, c.y - r * 0.92),
                Pos2::new(c.x + r * 0.98, c.y),
                Pos2::new(c.x - r * 0.65, c.y + r * 0.92),
            ];
            painter.add(egui::Shape::convex_polygon(pts, color, Stroke::NONE));
        }
        Icon::Pause => {
            let w = s * 0.19;
            let h = s * 0.64;
            let gap = s * 0.16;
            let left = Rect::from_center_size(Pos2::new(c.x - gap, c.y), Vec2::new(w, h));
            let right = Rect::from_center_size(Pos2::new(c.x + gap, c.y), Vec2::new(w, h));
            let cr = CornerRadius::same((w * 0.4).round() as u8);
            painter.rect_filled(left, cr, color);
            painter.rect_filled(right, cr, color);
        }
        Icon::Stop => {
            let box_rect = Rect::from_center_size(c, Vec2::splat(s * 0.54));
            painter.rect_filled(box_rect, CornerRadius::same(3), color);
        }
        Icon::Prev => {
            let bar = Rect::from_center_size(
                Pos2::new(c.x - s * 0.27, c.y),
                Vec2::new(s * 0.12, s * 0.56),
            );
            painter.rect_filled(bar, CornerRadius::same(1), color);
            let pts = vec![
                Pos2::new(c.x + s * 0.30, c.y - s * 0.28),
                Pos2::new(c.x - s * 0.16, c.y),
                Pos2::new(c.x + s * 0.30, c.y + s * 0.28),
            ];
            painter.add(egui::Shape::convex_polygon(pts, color, Stroke::NONE));
        }
        Icon::Next => {
            let bar = Rect::from_center_size(
                Pos2::new(c.x + s * 0.27, c.y),
                Vec2::new(s * 0.12, s * 0.56),
            );
            painter.rect_filled(bar, CornerRadius::same(1), color);
            let pts = vec![
                Pos2::new(c.x - s * 0.30, c.y - s * 0.28),
                Pos2::new(c.x + s * 0.16, c.y),
                Pos2::new(c.x - s * 0.30, c.y + s * 0.28),
            ];
            painter.add(egui::Shape::convex_polygon(pts, color, Stroke::NONE));
        }
        Icon::VolumeHigh => {
            let body = vec![
                Pos2::new(c.x - s * 0.36, c.y - s * 0.14),
                Pos2::new(c.x - s * 0.16, c.y - s * 0.14),
                Pos2::new(c.x + s * 0.06, c.y - s * 0.34),
                Pos2::new(c.x + s * 0.06, c.y + s * 0.34),
                Pos2::new(c.x - s * 0.16, c.y + s * 0.14),
                Pos2::new(c.x - s * 0.36, c.y + s * 0.14),
            ];
            painter.add(egui::Shape::convex_polygon(body, color, Stroke::NONE));
            paint_arc(painter, Pos2::new(c.x + s * 0.06, c.y), s * 0.18, -0.75, 0.75, thin);
            paint_arc(painter, Pos2::new(c.x + s * 0.06, c.y), s * 0.31, -0.82, 0.82, thin);
        }
        Icon::VolumeMuted => {
            let body = vec![
                Pos2::new(c.x - s * 0.38, c.y - s * 0.14),
                Pos2::new(c.x - s * 0.18, c.y - s * 0.14),
                Pos2::new(c.x + s * 0.04, c.y - s * 0.34),
                Pos2::new(c.x + s * 0.04, c.y + s * 0.34),
                Pos2::new(c.x - s * 0.18, c.y + s * 0.14),
                Pos2::new(c.x - s * 0.38, c.y + s * 0.14),
            ];
            painter.add(egui::Shape::convex_polygon(body, color, Stroke::NONE));
            let x0 = c.x + s * 0.14;
            let x1 = c.x + s * 0.38;
            let y0 = c.y - s * 0.13;
            let y1 = c.y + s * 0.13;
            painter.line_segment([Pos2::new(x0, y0), Pos2::new(x1, y1)], stroke);
            painter.line_segment([Pos2::new(x1, y0), Pos2::new(x0, y1)], stroke);
        }
        Icon::AudioTracks => {
            // 4 sleek equalizer bars
            let heights = [0.34, 0.72, 0.50, 0.64];
            let bar_w = s * 0.12;
            let step = s * 0.21;
            let start_x = c.x - step * 1.5;
            for (i, h) in heights.iter().enumerate() {
                let x = start_x + (i as f32) * step;
                let r = Rect::from_center_size(Pos2::new(x, c.y), Vec2::new(bar_w, s * h));
                painter.rect_filled(r, CornerRadius::same(2), color);
            }
        }
        Icon::Subtitles => {
            let box_r = Rect::from_center_size(c, Vec2::new(s * 0.76, s * 0.56));
            painter.rect_stroke(box_r, CornerRadius::same(3), thin, egui::StrokeKind::Middle);
            let y1 = c.y + s * 0.04;
            let y2 = c.y + s * 0.15;
            painter.line_segment(
                [Pos2::new(c.x - s * 0.24, y1), Pos2::new(c.x - s * 0.02, y1)],
                thin,
            );
            painter.line_segment(
                [Pos2::new(c.x + s * 0.06, y1), Pos2::new(c.x + s * 0.24, y1)],
                thin,
            );
            painter.line_segment(
                [Pos2::new(c.x - s * 0.24, y2), Pos2::new(c.x + s * 0.12, y2)],
                thin,
            );
        }
        Icon::AspectRatio => {
            let outer = Rect::from_center_size(c, Vec2::new(s * 0.78, s * 0.54));
            painter.rect_stroke(outer, CornerRadius::same(3), thin, egui::StrokeKind::Middle);
            // Corner expansion ticks inside
            let d = s * 0.13;
            let tl = outer.left_top() + Vec2::new(s * 0.11, s * 0.11);
            painter.line_segment([tl, tl + Vec2::new(d, 0.0)], thin);
            painter.line_segment([tl, tl + Vec2::new(0.0, d)], thin);
            let br = outer.right_bottom() - Vec2::new(s * 0.11, s * 0.11);
            painter.line_segment([br, br - Vec2::new(d, 0.0)], thin);
            painter.line_segment([br, br - Vec2::new(0.0, d)], thin);
        }
        Icon::FullscreenEnter => {
            let r = s * 0.34;
            let leg = s * 0.22;
            let corners = [
                (Pos2::new(c.x - r, c.y - r), Vec2::new(leg, 0.0), Vec2::new(0.0, leg)),
                (Pos2::new(c.x + r, c.y - r), Vec2::new(-leg, 0.0), Vec2::new(0.0, leg)),
                (Pos2::new(c.x - r, c.y + r), Vec2::new(leg, 0.0), Vec2::new(0.0, -leg)),
                (Pos2::new(c.x + r, c.y + r), Vec2::new(-leg, 0.0), Vec2::new(0.0, -leg)),
            ];
            for (p, dx, dy) in corners {
                painter.line_segment([p, p + dx], stroke);
                painter.line_segment([p, p + dy], stroke);
            }
        }
        Icon::FullscreenExit => {
            let r = s * 0.14;
            let leg = s * 0.22;
            let corners = [
                (Pos2::new(c.x - r, c.y - r), Vec2::new(-leg, 0.0), Vec2::new(0.0, -leg)),
                (Pos2::new(c.x + r, c.y - r), Vec2::new(leg, 0.0), Vec2::new(0.0, -leg)),
                (Pos2::new(c.x - r, c.y + r), Vec2::new(-leg, 0.0), Vec2::new(0.0, leg)),
                (Pos2::new(c.x + r, c.y + r), Vec2::new(leg, 0.0), Vec2::new(0.0, leg)),
            ];
            for (p, dx, dy) in corners {
                painter.line_segment([p, p + dx], stroke);
                painter.line_segment([p, p + dy], stroke);
            }
        }
        Icon::Tv => {
            let screen = Rect::from_center_size(
                Pos2::new(c.x, c.y - s * 0.05),
                Vec2::new(s * 0.74, s * 0.52),
            );
            painter.rect_stroke(screen, CornerRadius::same(3), thin, egui::StrokeKind::Middle);
            painter.line_segment(
                [
                    Pos2::new(c.x - s * 0.18, c.y + s * 0.31),
                    Pos2::new(c.x + s * 0.18, c.y + s * 0.31),
                ],
                stroke,
            );
            painter.line_segment(
                [
                    Pos2::new(c.x, c.y + s * 0.21),
                    Pos2::new(c.x, c.y + s * 0.31),
                ],
                thin,
            );
        }
        Icon::StarFilled => {
            paint_star(painter, c, s * 0.38, s * 0.17, color, true);
        }
        Icon::StarOutline => {
            paint_star(painter, c, s * 0.38, s * 0.17, color, false);
        }
        Icon::Clock => {
            painter.circle_stroke(c, s * 0.34, thin);
            painter.line_segment([c, Pos2::new(c.x, c.y - s * 0.20)], stroke);
            painter.line_segment([c, Pos2::new(c.x + s * 0.16, c.y + s * 0.06)], stroke);
        }
        Icon::Plus => {
            let r = s * 0.28;
            painter.line_segment([Pos2::new(c.x - r, c.y), Pos2::new(c.x + r, c.y)], stroke);
            painter.line_segment([Pos2::new(c.x, c.y - r), Pos2::new(c.x, c.y + r)], stroke);
        }
        Icon::Folder => {
            let body = Rect::from_min_max(
                Pos2::new(c.x - s * 0.36, c.y - s * 0.18),
                Pos2::new(c.x + s * 0.36, c.y + s * 0.28),
            );
            painter.rect_stroke(body, CornerRadius::same(2), thin, egui::StrokeKind::Middle);
            let tab = [
                Pos2::new(c.x - s * 0.36, c.y - s * 0.18),
                Pos2::new(c.x - s * 0.30, c.y - s * 0.30),
                Pos2::new(c.x - s * 0.04, c.y - s * 0.30),
                Pos2::new(c.x + s * 0.04, c.y - s * 0.18),
            ];
            painter.add(egui::Shape::line(tab.to_vec(), thin));
        }
        Icon::Settings => {
            painter.circle_stroke(c, s * 0.15, thin);
            painter.circle_stroke(c, s * 0.28, thin);
            for i in 0..6 {
                let a = (i as f32) * (TAU / 6.0);
                let p0 = Pos2::new(c.x + a.cos() * s * 0.26, c.y + a.sin() * s * 0.26);
                let p1 = Pos2::new(c.x + a.cos() * s * 0.37, c.y + a.sin() * s * 0.37);
                painter.line_segment([p0, p1], stroke);
            }
        }
        Icon::Sidebar => {
            let outer = Rect::from_center_size(c, Vec2::new(s * 0.72, s * 0.58));
            painter.rect_stroke(outer, CornerRadius::same(3), thin, egui::StrokeKind::Middle);
            let split_x = outer.left() + outer.width() * 0.34;
            painter.line_segment(
                [Pos2::new(split_x, outer.top()), Pos2::new(split_x, outer.bottom())],
                thin,
            );
        }
        Icon::Refresh => {
            paint_arc(painter, c, s * 0.29, -2.5, 1.85, stroke);
            // Arrow head
            let tip = Pos2::new(c.x + 1.85_f32.cos() * s * 0.29, c.y + 1.85_f32.sin() * s * 0.29);
            painter.line_segment([tip, tip + Vec2::new(-s * 0.14, -s * 0.04)], thin);
            painter.line_segment([tip, tip + Vec2::new(s * 0.04, -s * 0.15)], thin);
        }
        Icon::Search => {
            let center = Pos2::new(c.x - s * 0.07, c.y - s * 0.07);
            painter.circle_stroke(center, s * 0.24, thin);
            painter.line_segment(
                [
                    center + Vec2::splat(s * 0.17),
                    Pos2::new(c.x + s * 0.33, c.y + s * 0.33),
                ],
                stroke,
            );
        }
        Icon::Close => {
            let r = s * 0.24;
            painter.line_segment(
                [Pos2::new(c.x - r, c.y - r), Pos2::new(c.x + r, c.y + r)],
                stroke,
            );
            painter.line_segment(
                [Pos2::new(c.x + r, c.y - r), Pos2::new(c.x - r, c.y + r)],
                stroke,
            );
        }
        Icon::LumenLogo => {
            // Rounded luminous emblem with layered glow + play prism
            let bg = Rect::from_center_size(c, Vec2::splat(s * 0.92));
            painter.rect_filled(bg, CornerRadius::same((s * 0.26) as u8), color);
            let inner = Rect::from_center_size(c, Vec2::splat(s * 0.62));
            paint_icon(painter, inner, Icon::Play, Color32::from_rgb(7, 9, 15));
        }
    }
}

/// Paints a live animated 3-bar equalizer for the currently playing channel.
pub fn paint_equalizer(painter: &Painter, rect: Rect, time: f64, color: Color32) {
    let w = (rect.width() / 5.0).max(2.0);
    let gap = w * 0.65;
    let total_w = w * 3.0 + gap * 2.0;
    let start_x = rect.center().x - total_w * 0.5;

    for i in 0..3 {
        let phase = time * (5.2 + i as f64 * 1.7) + (i as f64 * 1.9);
        let frac = 0.28 + 0.72 * ((phase.sin() * 0.5 + 0.5) as f32);
        let h = rect.height() * frac;
        let x = start_x + (i as f32) * (w + gap);
        let bar = Rect::from_min_max(
            Pos2::new(x, rect.bottom() - h),
            Pos2::new(x + w, rect.bottom()),
        );
        painter.rect_filled(bar, CornerRadius::same(1), color);
    }
}

fn paint_arc(
    painter: &Painter,
    center: Pos2,
    radius: f32,
    start_rad: f32,
    end_rad: f32,
    stroke: Stroke,
) {
    let steps = 14;
    let mut pts = Vec::with_capacity(steps + 1);
    for i in 0..=steps {
        let t = i as f32 / steps as f32;
        let a = start_rad + (end_rad - start_rad) * t;
        pts.push(Pos2::new(center.x + a.cos() * radius, center.y + a.sin() * radius));
    }
    painter.add(egui::Shape::line(pts, stroke));
}

fn paint_star(
    painter: &Painter,
    center: Pos2,
    outer_r: f32,
    inner_r: f32,
    color: Color32,
    filled: bool,
) {
    let mut pts = Vec::with_capacity(10);
    for i in 0..10 {
        let a = -std::f32::consts::FRAC_PI_2 + (i as f32) * (TAU / 10.0);
        let r = if i % 2 == 0 { outer_r } else { inner_r };
        pts.push(Pos2::new(center.x + a.cos() * r, center.y + a.sin() * r));
    }
    if filled {
        // Fan triangles from center so concave star fills cleanly
        for i in 0..10 {
            let next = (i + 1) % 10;
            painter.add(egui::Shape::convex_polygon(
                vec![center, pts[i], pts[next]],
                color,
                Stroke::NONE,
            ));
        }
    } else {
        painter.add(egui::Shape::closed_line(pts, Stroke::new(1.5_f32, color)));
    }
}
