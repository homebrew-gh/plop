#[tokio::main]
async fn main() {
    homebrew_server::cli::main(plop::app, vec![]).await;
}
