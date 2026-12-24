import os

project = "MyTube for Android"
extensions = ["myst_parser", "sphinx_rtd_theme"]
exclude_patterns = ["_build", "Thumbs.db", ".DS_Store"]
myst_heading_anchors = 3
nitpicky = True

html_theme = "sphinx_rtd_theme"
html_title = f"{project} documentation"
html_show_copyright = False
html_baseurl = os.environ.get("READTHEDOCS_CANONICAL_URL", "")
