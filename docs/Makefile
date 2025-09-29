# Makefile for LaTeX document compilation
# Usage: make [target]

MAIN = project_report
BIBTEX = references

# Default target
all: $(MAIN).pdf

# Compile PDF with proper cross-references and bibliography
$(MAIN).pdf: $(MAIN).tex $(BIBTEX).bib
@echo "Compiling LaTeX document..."
pdflatex $(MAIN).tex
bibtex $(MAIN).aux
pdflatex $(MAIN).tex
pdflatex $(MAIN).tex
@echo "Compilation complete: $(MAIN).pdf"

# Quick compile without bibliography
quick: $(MAIN).tex
@echo "Quick compile (no bibliography)..."
pdflatex $(MAIN).tex
@echo "Quick compilation complete: $(MAIN).pdf"

# Clean auxiliary files
clean:
@echo "Cleaning auxiliary files..."
rm -f *.aux *.log *.bbl *.blg *.toc *.out *.lof *.lot *.fls *.fdb_latexmk *.synctex.gz
@echo "Clean complete."

# Clean everything including PDF
cleanall: clean
@echo "Removing PDF output..."
rm -f $(MAIN).pdf
@echo "All files cleaned."

# View PDF (if available)
view: $(MAIN).pdf
@if command -v evince > /dev/null 2>&1; then \
evince $(MAIN).pdf & \
elif command -v xdg-open > /dev/null 2>&1; then \
xdg-open $(MAIN).pdf & \
else \
echo "No PDF viewer found. Please open $(MAIN).pdf manually."; \
fi

# Help target
help:
@echo "Available targets:"
@echo "  all      - Compile PDF with bibliography (default)"
@echo "  quick    - Quick compile without bibliography"
@echo "  clean    - Remove auxiliary files"
@echo "  cleanall - Remove all generated files including PDF"
@echo "  view     - Open PDF with default viewer"
@echo "  help     - Show this help message"

.PHONY: all quick clean cleanall view help
