# penTex

Write a calculation by hand, check how the program read it, and keep working with the result. penTex is a Java desktop math notebook. Its **Math Lab** window brings a drawing canvas, a reusable History and a PDF editor onto the same board.

## Team Information

### Team Members

- Yuanmo Zha
- Haoxiang Zhao
- Bojun Yang
- Haoyu Wang

The four members signed the [team contract](TeamContract.md).

---

## Project Description

### Domain

Mathematics education and note-taking. A student can draw an expression, turn the ink into LaTeX, calculate an answer or open a plot, then use that work in a document. For example, a student investigating a quadratic can solve an equation on the canvas, explore a related parabola in a graph card and place the graph beside a written explanation in PDF Studio.

The desktop app recognizes handwriting with a bundled model and draws graphs locally. Integrals have one external dependency at calculation time. The app asks Newton for an antiderivative, then evaluates finite bounds itself. A saved canvas preserves the editable board, History keeps individual items for reuse, and PDF Studio saves its own editable documents and exports printable PDFs.

---

## User Stories

### User Story 1 — Read handwritten notation

As a student writing a fraction or radical, I want to see the expression the notebook recognized so I can correct the ink before using it.

### User Story 2 — Calculate on the page

As a student checking an exercise, I want the answer beside the expression I wrote so that the calculation stays legible when I return to my notes.

### User Story 3 — Explore a relationship

As a student studying a function, I want to change the visible range and inspect its graph. When I write a differential equation, I want to see how solutions behave from different starting points.

### User Story 4 — Turn working notes into a handout

As a student preparing a submission, I want to retrieve earlier results and plots, arrange them with explanatory text, and export a document I can share.

---

## Use Cases

The primary actor in each case is the student using the **Math Lab** window. The numbered steps describe the normal path. Each case also identifies its starting state, outcome and an alternative path.

### Use Case 1 — Recognize and keep a formula

**Starts with** ink on the canvas. **Supports** story 1.

1. Lasso one expression, or write a calculation ending in an equals sign and pause.
2. The canvas groups the strokes and captures an image with a formula ID and revision. A background worker crops and scales it, then the local model decodes it into LaTeX.
3. Inspect the reading in the popup. For a lassoed expression, choose **Recognize** to keep it in History. A function definition goes through the evaluator so subsequent calculations can use it.

**Outcome and alternatives.** Reading ink alone leaves the archive untouched. If the reading is wrong, edit the strokes or change the selection. A late reading of a superseded revision is discarded. A failed reading produces a notice beside the formula. [Canvas interaction](src/main/java/view/canvas/AnswerCanvasPage.java) · [Model adapter](src/main/java/data_access/VitalMiniFormulaRecognizer.java)

### Use Case 2 — Calculate an answer

**Starts with** a recognized expression and an available **Calculate** action. **Supports** story 2.

1. Write `2+3=`, pause, inspect the reading and choose **Calculate**.
2. The controller passes the existing reading to the evaluator. It tokenizes the expression, parses it and evaluates it in a context that can resolve previously defined functions.
3. The presenter publishes a result. The canvas checks the formula revision, places the answer by the ink and passes the calculation to the collector for reuse. The example gives `5`. For `x^2=4`, the evaluator can present two solutions.

**Outcome and alternatives.** A definition such as `f(x)=x^2+1` registers a function in the current session. Invalid syntax or an unsupported calculation produces a notice. The expression can still be kept without a numerical result. [Evaluator](src/main/java/use_case/evaluate/EvaluateInteractor.java) · [Worked cases](src/test/java/use_case/evaluate/EvaluateInteractorTest.java)

**Integral variant.** The same button routes an integral to a separate interactor. For the integral of x² from 0 to 3, Newton supplies x³/3 and the app evaluates the endpoints to obtain 9. Unreadable bounds, a connection failure or an unusable service response produces an integral-specific result or error through the presenter. [Integral interactor](src/main/java/use_case/integrate/IntegrateInteractor.java)

### Use Case 3 — Create and explore a plot

**Starts with** a recognized graphable expression. **Supports** story 3.

1. Lasso a function such as `y=x^2` and choose **Graph**. The graph interactor parses it, constructs a plot and saves it in a new graph session.
2. Pan, zoom or request a value on the card. Its explore controller uses the same session and republishes the updated view. Other cards retain their own ranges.
3. Drag a graph into the document or reuse it through History. A saved graph definition carries the expressions and axis ranges needed to rebuild an interactive view.

**Outcome and alternatives.** The renderer can draw explicit curves and surfaces, and supported implicit equations. Invalid ranges or incompatible overlays are reported by the graph use case. For a recognized differential equation such as `y'=y(1-y)`, choose **Phase Portrait**. Its separate session computes a direction field and lets the student trace a solution. A two-variable autonomous system can produce a phase-plane portrait. [Graph creation](src/main/java/use_case/graph_function/GraphFunctionInteractor.java) · [Phase portrait examples](src/test/java/use_case/phase_portrait/PhasePortraitInteractorTest.java)

### Use Case 4 — Compose and export a PDF

**Starts with** an open board and a calculation or graph to reuse. **Supports** story 4.

1. Open History, then double-click an item to import it into PDF Studio, or drag it to the document. Add body text and position the material on the page.
2. Use **Save** to keep an editable document. Pages can contain flowing text, formulas, headings, tables, columns and positioned pictures or notes.
3. Choose **Export PDF** and a destination. The editor prepares any live graph snapshots, then passes the document through the export use case to the PDFBox adapter, which paints the A4 pages. For eligible placed materials, the exporter adds an appendix with copyable formula and result text.

**Outcome and alternatives.** The exported PDF can be shared and the named project can be reopened for editing. Canceling the file chooser leaves the document open. An output error is reported in the editor. A document containing only body text has no material appendix. [Document editor](src/main/java/pdf_editor/use_case/DocumentEditor.java) · [PDF output](src/main/java/pdf_editor/data_access/PdfExporter.java)

### Use Case 5 — Resume a canvas or reuse one item

**Starts with** work on the board. **Supports** stories 1 and 4.

1. Choose **Save** and give the canvas a name. Subsequent saves update that canvas. **Save As** creates an independent ID.
2. Open a saved canvas to restore strokes, grouped formulas and answers, placed assets and the viewport. On startup the app attempts to reopen the most recently modified saved canvas.
3. To reuse only one result, open History. The repository refreshes repeated content and the presenter lists recent items first. Clearing ink from the board leaves archived material available.

**Outcome and alternatives.** On closing a canvas with unsaved changes the student can save, discard or cancel. A failed write is reported and can be retried. An older graph entry with just a PNG remains usable as an image. [Canvas dialogs](src/main/java/view/board/CanvasWorkspaceDialogs.java) · [Archive](src/main/java/history/use_case/HistoryInteractor.java)

---

## Minimal Viable Product (MVP)

A demonstration can start with handwriting, produce an answer and a graph, then export a page containing that work. This table identifies the four lead use cases from their implementation history. The team contract records membership, and the linked changes show the basis for each attribution. Later integration involved multiple contributors.

| Team Member | MVP Use Case |
|-------------|--------------|
| Yuanmo Zha | UC1 — Read handwritten math as LaTeX. [Java model implementation](https://github.com/ZzzymFr/penTex/commit/a64ef1e) |
| Haoxiang Zhao | UC2 — Evaluate an expression and present the result. [Evaluator and application wiring](https://github.com/ZzzymFr/penTex/commit/dccf3e8) |
| Haoyu Wang | UC3 — Turn a recognized function into a graph. [Initial graph use case](https://github.com/ZzzymFr/penTex/commit/662ba4b) |
| Bojun Yang | UC4 — Arrange math materials and export a PDF. [Initial PDF editor](https://github.com/ZzzymFr/penTex/commit/fa558bc) |

Phase portraits, remote antiderivatives, cross-panel graph restoration and editable document recovery extend that demonstration. They are implemented features.

---

## Entities

### Ink and expressions

| Entity | State | Operations and meaning |
|--------|-------|------------------------|
| `Stroke` / `InkPoint` | Ordered points, each with integer x/y and a timestamp | `addPoint` extends a stroke and `getPoints` supplies its samples for grouping and drawing. [Stroke](src/main/java/entity/Stroke.java) |
| `Integral` | Integrand tokens, variable and an optional pair of lower/upper bound token lists | `isDefinite()` selects the endpoint calculation. `getIntegrand()` supplies the part sent to the service. [Integral](src/main/java/entity/integral/Integral.java) |
| `Viewport` | Finite minimum and maximum on x and y | `panned` and `zoomed` return new viewing windows. A graph can change its range while retaining its mathematical definition. [Viewport](src/main/java/entity/graph/Viewport.java) |

### Work that can be reopened

| Entity | State | Operations and meaning |
|--------|-------|------------------------|
| `HistoryEntry` | ID, kind, title, formula, result, time, optional PNG/dimensions and graph definition | `contentKey()` identifies repeated material. `revisitedAt()` preserves its identity when reused. [HistoryEntry](src/main/java/history/domain/HistoryEntry.java) |
| `SavedCanvas` / `CanvasState` | Stable ID, name, modification time and a snapshot of ink, formulas, assets, zoom and offsets | The snapshot validates and copies its lists. The workspace uses `save` and `open` to preserve the ID across edits. [CanvasState](src/main/java/workspace/domain/CanvasState.java) · [CanvasWorkspace](src/main/java/workspace/use_case/CanvasWorkspace.java) |
| `PdfDocument` | Per-page body spans and placements with dimensions and positions | `body` and `placements` expose the two kinds of page content. `copy` gives undo, preview and export independent snapshots. [PdfDocument](src/main/java/pdf_editor/domain/PdfDocument.java) |

---

## API Usage

**API Name:** Newton math API, v2.

**Documentation:** [Newton operations and request format](https://github.com/aunyks/newton)

**How it is used in the program:** The integral adapter translates the integrand into Newton syntax, URL-encodes it and sends a keyless HTTP GET to `/api/v2/integrate/{expression}`. It reads the JSON `result` and translates it back to LaTeX. Finite bounds stay in the Java calculation. The HTTP adapter sets a five-second connect timeout and a fifteen-second request timeout. Unit tests use a substitute transport so service availability does not determine their results. [Newton adapter](src/main/java/data_access/newton/NewtonAntiderivativeGateway.java) · [HTTP client](src/main/java/data_access/newton/JdkNewtonHttp.java) · [Gateway tests](src/test/java/data_access/newton/NewtonAntiderivativeGatewayTest.java)

**Call verified.** On 6 December 2026 the production Java gateway returned the antiderivative x³/3 for x². Feeding that result into the production bounds evaluator for 0 through 3 returned `9.0`. The audit environment required its HTTPS proxy to be configured for the JVM. Recognition and graph rendering run locally.

---

## Design Diagrams

### UML Class Diagram

The diagram follows the calculation button. A controller accepts LaTeX through an input boundary. The router chooses the evaluator or the integral path. The use cases depend on interfaces for output, function storage and remote integration. The desktop composition root supplies their implementations. [Calculation wiring](src/main/java/app/CalculationModule.java) · [Routing decision](src/main/java/use_case/integrate/IntegralRouter.java)

```mermaid
classDiagram
    class EvaluateInputBoundary {
        <<interface>>
        +execute(inputData)
    }
    class EvaluateOutputBoundary {
        <<interface>>
    }
    class AntiderivativeGateway {
        <<interface>>
        +find(integral)
    }
    class FunctionDataAccessInterface {
        <<interface>>
    }
    class IntegrateInputBoundary {
        <<interface>>
    }
    EvaluateController --> EvaluateInputBoundary
    EvaluateInputBoundary <|.. IntegralRouter
    IntegralRouter --> EvaluateInputBoundary : ordinary expression
    IntegralRouter --> IntegrateInputBoundary : integral
    EvaluateInputBoundary <|.. EvaluateInteractor
    IntegrateInputBoundary <|.. IntegrateInteractor
    EvaluateInteractor --> FunctionDataAccessInterface
    FunctionDataAccessInterface <|.. InMemoryFunctionDataAccessObject
    EvaluateInteractor --> EvaluateOutputBoundary
    EvaluateOutputBoundary <|.. EvaluatePresenter
    EvaluatePresenter --> MathLabViewModel
    IntegrateInteractor --> AntiderivativeGateway
    AntiderivativeGateway <|.. NewtonAntiderivativeGateway
```

### Sequence Diagrams

**From ink to an answer.** A worker serializes recognition and calculation. The view model signals completion back to the worker, which schedules the UI update on Swing's event thread. The student can continue editing ink while a reading is in flight. [Worker](src/main/java/view/canvas/AnswerWorker.java) · [Capture reader](src/main/java/view/canvas/CaptureReader.java)

```mermaid
sequenceDiagram
    actor Student
    participant Page as AnswerCanvasPage
    participant Worker as AnswerWorker
    participant Reader as CaptureReader
    participant Model as FormulaRecognizer adapter
    participant Calc as EvaluateController
    participant VM as MathLabViewModel
    Student->>Page: Lasso an expression
    Page->>Worker: Recognize this capture
    Worker->>Reader: Read the tagged image
    Reader->>Model: Recognize via shared canvas
    Model-->>Reader: LaTeX
    Reader-->>Worker: Recognized expression
    Worker-->>Page: Schedule popup for current revision
    Student->>Page: Select Calculate
    Page->>Worker: Calculate the cached reading
    Worker->>Calc: Execute expression
    Note over Calc,VM: Router selects interactor. Presenter sets result.
    VM-->>Worker: RESULT event
    Worker-->>Page: Deliver outcome on Swing event thread
    Page-->>Student: Show answer or notice
```

**From editable pages to a PDF.** The export use case receives an independent document snapshot. The same output adapter also implements the preview port, which renders pages from the PDF at 90 DPI. [Export use case](src/main/java/pdf_editor/use_case/PdfExportInteractor.java) · [PDFBox adapter](src/main/java/pdf_editor/data_access/PdfBoxOutputAdapter.java)

```mermaid
sequenceDiagram
    actor Student
    participant UI as PDF Studio
    participant C as PdfEditorController
    participant E as DocumentEditor
    participant U as PdfExportInteractor
    participant A as PdfBoxOutputAdapter
    participant P as PdfExporter
    Student->>UI: Export PDF and choose a destination
    UI->>UI: Prepare graph snapshots
    UI->>C: export(destination)
    C->>E: snapshot()
    E-->>C: PdfDocument copy
    C->>U: export(snapshot, destination)
    U->>A: export a copy through PdfExportGateway
    A->>P: Build and save PDF
    P-->>UI: Completion or I/O error through callers
```

### How the modules fit together

- **Window and lifecycle.** `app.Main` loads the model, attempts to warm up the TeX engine, and constructs the Swing window. `StackedAppBuilder` connects the drawing surface, calculation actions, independent graph sessions, History and PDF Studio. The window checks for unsaved canvas work before closing and releases the model after disposal. [Entry point](src/main/java/app/Main.java) · [Board wiring](src/main/java/app/StackedAppBuilder.java)
- **Math and display.** `entity` holds the parser, mathematical values and plot models. `use_case` coordinates evaluating, plotting and exploring. Controllers and presenters in `interface_adapter` convert between UI requests, use-case data and observable view state. Each graph card has its own session. The canvas and History formula editors share function definitions but use separate result models. [Graph sessions](src/main/java/app/GraphModule.java) · [Calculation module](src/main/java/app/CalculationModule.java)
- **Recognition.** The canvas supplies a raster to the small `FormulaRecognizer` interface. Its production adapter prepares the pixels and calls the Java decoder with beam width three. DJL executes the TorchScript operations and the tokenizer maps the resulting sequence to LaTeX. The adapter can be replaced by a test reader. [Recognizer](src/main/java/data_access/VitalMiniFormulaRecognizer.java) · [Decoder](src/main/java/model/vital_mini.java)
- **History, canvases and documents.** Each has its own repository boundary. The PDF launcher connects the board to a shared material store and a collector that also records items in History. The PDF controller manages document edits through a document editor and calls output ports for preview/export. Swing also directly coordinates selection, rendering and drag-and-drop between panels. Those interactions can be traced in the board wiring. [PDF composition](src/main/java/app/PdfStudioLauncher.java) · [History presenter](src/main/java/history/adapter/HistoryBoardPresenter.java) · [Canvas repository boundary](src/main/java/workspace/use_case/CanvasRepository.java)

---

## How to Run

Install a **JDK with Java 17 or newer**, **Maven 3** and Git. Launch in a graphical desktop session from the repository root. Maven resolves the Java dependencies, and DJL needs compatible PyTorch native libraries for your platform, downloaded or already cached. The trained weights, crop-scale parameters and tokenizer are included in the checkout. Python is only needed for model development. [Maven configuration](pom.xml) · [Model runtime](src/main/java/model/ModelRuntime.java)

```bash
git clone https://github.com/ZzzymFr/penTex.git
cd penTex
mvn compile exec:java
```

Wait for the **Math Lab** window. Lasso a short handwritten calculation, inspect the recognized expression, then choose **Calculate**. If startup fails, check the terminal and the timestamped file under `logs/`. Starting from another directory can prevent the app from locating the checkpoint or tokenizer. The device selector tries a usable GPU, then MPS on macOS, then CPU. [Startup](src/main/java/app/Main.java) · [Device selection](src/main/java/model/InferenceDevice.java)

### Build and test

Run these individually from the repository root. The first compiles the application. The second compiles and runs the JUnit Jupiter suite with Maven Surefire.

```bash
mvn compile
mvn test
```

For a calculation change, start with the evaluator and its presenter. For a persistence change, check both a round trip and the older saved representations. For a UI change crossing panels, the History integration tests exercise how one action updates several views. [Calculation tests](src/test/java/use_case/evaluate) · [Canvas storage tests](src/test/java/workspace) · [Cross-panel History tests](src/test/java/history/adapter/OneBoardHistoryIntegrationTest.java)

The Maven build targets Java 17. Its runtime dependencies include DJL API and the PyTorch engine (0.39.0), PDFBox (2.0.30), the Graphics2D bridge (0.47) and JLaTeXMath (1.0.7). JUnit Jupiter (5.10.2) is test-scoped. The repository contains no Maven wrapper or checked-in GitHub Actions workflow. [Build manifest](pom.xml)

### Runtime configuration and files

| Location or setting | What it controls |
|---------------------|------------------|
| `src/main/java/model/checkpoints/` | Model operations, tokenizer and preprocessing parameters. The running Java app loads `model_ops.pt`. |
| `ENGINE_CACHE_DIR` | DJL engine cache override. If unset, the app also checks for an existing `.runtime/djl` directory before leaving cache selection to DJL. |
| `tex-engine/`, `mathlab.texEngine`, `MATHLAB_TEX_ENGINE` | PDF Studio checks the Java system property, then the environment variable, then looks for the bundled engine tree. The bundle provides macOS and Windows binaries. Formulas can display through JLaTeXMath while TeX is unavailable. |
| `mathlab.texWork` | Java system property for writable TeX work and cache files. The platform defaults use the user's cache or temporary directory. |
| `pentex.reduceMotion` | Java system property that sets the initial reduced-motion preference for the board. |
| `~/.mathlab/history/` | One properties file per distinct archived item. Duplicate content refreshes its recency. |
| `~/.mathlab/canvases/` | Editable canvas snapshots in `.mlcanvas` files. |
| `~/.mathlab/pdf-documents/` | Named `.mlpdf` files are ZIP projects containing `main.tex` and any associated figure assets. The reader also accepts the earlier binary format. PDF Studio writes a separate `last-session.recovery` draft. |

Here `~` denotes the Java user's home directory. The editor typesets individual formulas with the optional engine. PDFBox writes the final document. [TeX configuration](src/main/java/pdf_editor/data_access/PdfTexTypesetter.java) · [Document storage](src/main/java/pdf_editor/data_access/FilePdfDocumentRepository.java) · [Motion preference](src/main/java/view/board/Motion.java)

---

## Notes

### Repository guide

| Path | What to find there |
|------|--------------------|
| [src/main/java](src/main/java) | Desktop entry point, Swing board, domain logic, Java inference, use cases, adapters and local repositories. |
| [src/main/resources](src/main/resources) | Bundled font and its license. |
| [src/test/java](src/test/java) | JUnit tests and standalone smoke/parity programs. The latter have their own entry points. |
| [src/neutral network](src/neutral%20network) | Python model, training and validation data, scripts, preprocessing and TorchScript export. The model developers can train the decoder with `train_decoder.py` and export operations for Java with `export_torchscript_ops.py`. Training dependencies are in [requirement.txt](requirement.txt) and the [macOS requirements](src/neutral%20network/requirement-mac.txt). |
| [tex-engine](tex-engine) | Native binaries, TeX tree, distribution material and engine fixtures. |
| [docs](docs) | Project audit, use-case and contribution records. |
| `target/`, `logs/`, `.runtime/` | Ignored local build output, run logs and optional development tools/caches. A fresh checkout uses the Maven build above. |

### How the implementation evolved

- **October 2026.** The Java handwriting model, evaluator, graph use case and PDF editor entered the project. The first graph implementation requested an image from QuickChart. [Initial graph implementation](https://github.com/ZzzymFr/penTex/commit/662ba4b)
- **November 2026.** Canvas, History and PDF editing came together on one board. Graphing moved to locally sampled plots with explorable sessions. Phase portraits and the Newton integrator followed. A later refactor split calculation and graph wiring, canvas commands and UI thread dispatch into smaller components. [One-board integration](https://github.com/ZzzymFr/penTex/commit/241d78d) · [Local plotting](https://github.com/ZzzymFr/penTex/commit/84b38d5) · [Phase portraits](https://github.com/ZzzymFr/penTex/commit/5fb495d) · [Newton integration](https://github.com/ZzzymFr/penTex/commit/b884bc1) · [Refactor](https://github.com/ZzzymFr/penTex/commit/a2b4137)
- **December 2026.** PDF Studio gained TeX formula rendering, richer page structure and LaTeX-project persistence. The PDF export path still uses PDFBox. [Document and rendering changes](https://github.com/ZzzymFr/penTex/commit/8e96695)

### Verification and limits

The December 2026 audit used the code at `8b8d5ac` in a disposable checkout. On Linux x86-64 with JDK 21, Maven 3.9.11 and cached DJL CPU libraries, the application compiled and displayed the Math Lab window on a virtual display. Running the production recognizer on a [tracked handwriting sample](src/neutral%20network/train/formulas_20261112/13_sqrt7.png) returned `\sqrt{7}`. A single training sample establishes that the pipeline runs. Recognition accuracy on unseen handwriting remains unmeasured here.

The Linux Maven suite reported **1,870 passed, 9 errors and 1 skipped** (1,880 total). All nine errors came from two suites that invoke a bundled native pdfTeX executable. There is no Linux binary in the bundle. The app itself launched using the Java formula renderer. This audit did not exercise the macOS or Windows binaries, GPU inference or a new training run. [Process tests](src/test/java/pdf_editor/data_access/PdfTexProcessesTest.java) · [Typesetter tests](src/test/java/pdf_editor/data_access/PdfTexTypesetterTest.java)
