import os
from pathlib import Path

import streamlit as st
from PIL import Image

from src.search_engine import INDEX_FILE, SemanticSearchEngine
from src.gallery_search import CONFIDENT_SCORE, gallery_search
from src.query_validation import query_error

# 1. Set page config for a persistent search sidebar and wide results area.
st.set_page_config(page_title="Semantic Photo Search", layout="wide", initial_sidebar_state="locked")

# 2. Keep the controls compact and reserve the rest of the viewport for results.
st.markdown("""
    <style>
    #MainMenu {visibility: hidden;}
    footer {visibility: hidden;}

    .block-container {
        max-width: none;
        padding: 2rem 3rem;
    }

    [data-testid="stSidebar"][aria-expanded="true"],
    [data-testid="stSidebar"][aria-expanded="true"] > div:first-child {
        min-width: 240px !important;
        max-width: 520px !important;
    }

    [data-testid="stSidebar"] {
        border-right: 1px solid rgba(128, 128, 128, 0.2);
    }

    div.stButton > button {
        width: 100%;
        border-radius: 12px;
        padding: 0.55rem 1rem;
    }

    [data-testid="stImage"] {
        margin-bottom: 0.5rem;
    }

    @media (max-width: 768px) {
        [data-testid="stSidebar"][aria-expanded="true"],
        [data-testid="stSidebar"][aria-expanded="true"] > div:first-child {
            min-width: min(240px, 82vw) !important;
            max-width: min(520px, 82vw) !important;
        }

        .block-container {
            padding: 1.5rem 1rem;
        }
    }
    </style>
""", unsafe_allow_html=True)


@st.cache_resource(max_entries=1)
def load_engine(filepath, modified_time, engine_version):
    # Streamlit includes the file timestamp in the resource cache key.
    return SemanticSearchEngine(filepath)


def show_photo(path, **options):
    try:
        with Image.open(path) as photo:
            st.image(photo, alt=f"Photo: {os.path.basename(path)}", **options)
    except (OSError, ValueError, Image.DecompressionBombError) as exc:
        st.warning(f"Could not display {os.path.basename(path)}: {exc}")


def set_query(value):
    st.session_state.search_query = value


with st.sidebar:
    st.title("🔍 Gallery Search")
    st.caption("Find a moment in your photo library.")
    query = st.text_input("Search your photos", key="search_query",
                          placeholder="e.g. a dog or San Diego sunsets")
    st.caption("Try a search")
    st.button("🐶 Dog", on_click=set_query, args=("dog",))
    st.button("🌅 Sunsets", on_click=set_query, args=("sunset",))
    st.button("📄 Docs", on_click=set_query, args=("document",))

try:
    with st.spinner("Loading engine..."):
        engine_file = Path(__file__).parent / "src" / "search_engine.py"
        engine = load_engine(INDEX_FILE, os.path.getmtime(INDEX_FILE), engine_file.stat().st_mtime_ns)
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

with st.sidebar:
    st.subheader("Search settings")
    top_k = st.slider("Number of results to fetch", 1, limit, min(10, limit)) if limit > 1 else 1

if not query.strip():
    st.title("Your photo library")
    st.caption("Search by describing what's in the picture.")
    st.info("Enter a description in the sidebar to see matching photos.")
elif error := query_error(query, engine.processor.tokenizer):
    st.warning(error)
else:
    with st.spinner("Searching..."):
        results = gallery_search(engine, query, top_k)
    st.title("Search results")
    if not results:
        st.info(f"No relevant images found for “{query}”.")
    elif results[0]["score"] < CONFIDENT_SCORE:
        st.info(f"Possible match for “{query}”. Try a more specific description.")
        show_photo(results[0]["image_path"], width=320)
    else:
        best = results[0]
        best_score = best["score"]
        st.caption(f"Matches for “{query}”")
        st.divider()
        st.subheader("Best match")
        show_photo(best["image_path"], width="stretch")
        st.caption(f"Similarity score: {best_score:.3f}")

        related = results[1:]
        if related:
            st.subheader("More like this")
            columns = st.columns(3)
            for i, result in enumerate(related):
                with columns[i % 3]:
                    show_photo(result["image_path"], width="stretch")
                    st.caption(f"Similarity score: {result['score']:.3f}")
