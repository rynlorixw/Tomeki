
use kuroha_sources::{model::SignedIndex, SourceRegistry};
fn main() {
    let bytes = std::fs::read("/tmp/tomeki-index-current.json").unwrap();
    let index: SignedIndex = serde_json::from_slice(&bytes).unwrap();
    let registry = SourceRegistry::from_signed_index(&index, "EG2W/egtclLiX7eOmdGYz5vf/HNIqqrIKDJIp6KAaqY=", 30).unwrap();
    println!("Verified and registered {} configurations", registry.len());
}
