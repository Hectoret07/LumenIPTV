fn main() {
    #[cfg(windows)]
    {
        let mut res = winres::WindowsResource::new();
        res.set_icon("assets/lumen-iptv.ico");
        res.set("ProductName", "LumenIPTV");
        res.set("FileDescription", "LumenIPTV — Reproductor IPTV Nativo");
        if let Err(err) = res.compile() {
            println!("cargo:warning=No se pudo incrustar el icono de Windows: {err}");
        }
    }
}
