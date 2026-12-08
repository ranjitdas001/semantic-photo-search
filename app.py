import os

import streamlit as st
from PIL import Image

from src.search_engine import INDEX_FILE, SemanticSearchEngine

# 1. Set page config for mobile-friendly layout
st.set_page_config(page_title="Semantic Photo Search", layout="centered", initial_sidebar_state="collapsed")

# 2. Custom CSS for App-like UI (Pills and clean spacing)
st.markdown("""
    <style>
    /* Hide main menu and footer for a clean app feel */
    #MainMenu {visibility: hidden;}
    footer {visibility: hidden;}
    header {visibility: hidden;}

    /* Adjust top padding */
    .block-container {
        padding-top: 2rem;
        padding-bottom: 2rem;
    }

    /* Style buttons to look like rounded suggested chips */
    div.stButton > button {
        border-radius: 20px;
        padding: 0.2rem 1rem;
        height: auto;
        background-color: transparent;
        border: 1px solid #d3d3d3;
    }

    /* Hide standard image padding to mimic a tight gallery grid */
    [data-testid="stImage"] {
        margin-bottom: -10px;
    }
    </style>
""", unsafe_allow_html=True)


@st.cache_resource(max_entries=1)
def load_engine(filepath, modified_time):
    # Streamlit includes the file timestamp in the resource cache key.
    return SemanticSearchEngine(filepath)


def show_photo(path, **options):
    try:
        with Image.open(path) as photo:
            st.image(photo, **options)
    except (OSError, ValueError, Image.DecompressionBombError) as exc:
        st.warning(f"Could not display {os.path.basename(path)}: {exc}")


def set_query(value):
    st.session_state.search_query = value


st.title("🔍 Gallery Search")
try:
    with st.spinner("Loading engine..."):
        engine = load_engine(INDEX_FILE, os.path.getmtime(INDEX_FILE))
except FileNotFoundError:
    st.error("Index missing. Run python -m src.image_indexer to index your photos.")
    st.stop()
except (ValueError, RuntimeError, OSError) as exc:
    st.error(str(exc))
    st.stop()

limit = min(20, len(engine.image_paths))
if not limit:
    st.info("Index is empty. Run the indexer to add photos.")
    st.stop()

query = st.text_input("Search your photos...", key="search_query",
                      placeholder="e.g. 'A dog' or 'San Diego sunsets'")
st.caption("Suggested")
dog, sunset, docs, _ = st.columns([1.2, 1.5, 1.2, 2])
dog.button("🐶 Dog", on_click=set_query, args=("dog",))
sunset.button("🌅 Sunsets", on_click=set_query, args=("sunset",))
docs.button("📄 Docs", on_click=set_query, args=("document",))

with st.expander("⚙️ Search Settings"):
    top_k = st.slider("Number of results to fetch", 1, limit, min(10, limit)) if limit > 1 else 1

if query.strip():
    with st.spinner("Searching..."):
        results = engine.search(query, top_k)
    best = results[0]
    best_score = best["score"]
    st.divider()
    if best_score < 0.22:
        st.info(f"😕 No exact matches found for '{query}'.")
        st.caption(f"Closest guess (low confidence score: {best_score:.3f}):")
        show_photo(best["image_path"], width=250)
    else:
        show_photo(best["image_path"], use_container_width=True)
        st.caption(f"Top Match (Score: {best_score:.3f})")
        columns = st.columns(3)
        for i, result in enumerate(results[1:]):
            if result["score"] >= max(0.22, best_score - 0.04):
                with columns[i % 3]:
                    show_photo(result["image_path"], use_container_width=True)
