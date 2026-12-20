import { MovieReviews } from './Aftercare'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, apiRequest } from './api'
import type { AccountProfile, Movie } from './api'
import './MovieCatalogue.css'
import { artwork, showLink, upcoming } from './artwork'
import { Spotlight } from './Spotlight'

interface MovieCatalogueProps {
  account: AccountProfile | null
}

interface MovieFilters {
  search: string
  genre: string
  language: string
  sort: string
}

interface MovieForm {
  title: string
  description: string
  durationMin: string
  language: string
  genre: string
  trailerUrl: string
}

const EMPTY_FILTERS: MovieFilters = {
  search: '',
  genre: '',
  language: '',
  sort: 'TITLE_ASC',
}

const EMPTY_MOVIE_FORM: MovieForm = {
  title: '',
  description: '',
  durationMin: '120',
  language: '',
  genre: '',
  trailerUrl: '',
}

export default function MovieCatalogue({ account }: MovieCatalogueProps) {
  const [city, setCity] = useState('')
  const [view, setView] = useState('All movies')
  const [calendar, setCalendar] = useState<{movie_id:number;city:string;branch:string;day:string;time:string}[]>([])
  const [calendarError, setCalendarError] = useState(false)
  useEffect(()=>{
    let active = true
    apiRequest<typeof calendar>('/api/v1/movies/schedule').then(data=>{ if(active) setCalendar(data) })
      .catch(()=>{if(active) setCalendarError(true)})
    return ()=>{active=false}
  },[])
  const isSuperAdmin = account?.role === 'SUPER_ADMIN'
  const [movies, setMovies] = useState<Movie[]>([])
  const [genres, setGenres] = useState<string[]>([])
  const [languages, setLanguages] = useState<string[]>([])
  const [filters, setFilters] = useState<MovieFilters>(EMPTY_FILTERS)
  const [selectedMovie, setSelectedMovie] = useState<Movie | null>(null)
  const [editing, setEditing] = useState(false)
  const [editingId, setEditingId] = useState<number | null>(null)
  const [movieForm, setMovieForm] = useState<MovieForm>(EMPTY_MOVIE_FORM)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const posterInput = useRef<HTMLInputElement>(null)

  useEffect(() => {
    let cancelled = false
    async function loadInitialData() {
      setLoading(true)
      try {
        const [items, genreItems, languageItems] = await Promise.all([
          apiRequest<Movie[]>(isSuperAdmin ? '/api/v1/admin/movies' : '/api/v1/movies'),
          apiRequest<string[]>('/api/v1/movies/genres'),
          apiRequest<string[]>('/api/v1/movies/languages'),
        ])
        if (!cancelled) {
          setMovies(items)
          setGenres(genreItems)
          setLanguages(languageItems)
          setError('')
        }
      } catch (requestError) {
        if (!cancelled) setError(messageFor(requestError))
      } finally {
        if (!cancelled) setLoading(false)
      }
    }
    void loadInitialData()
    return () => {
      cancelled = true
    }
  }, [isSuperAdmin])

  function listUrl(nextFilters: MovieFilters) {
    const query = new URLSearchParams()
    if (nextFilters.search.trim()) query.set('search', nextFilters.search.trim())
    if (nextFilters.genre) query.set('genre', nextFilters.genre)
    if (nextFilters.language) query.set('language', nextFilters.language)
    query.set('sort', nextFilters.sort)
    const path = isSuperAdmin ? '/api/v1/admin/movies' : '/api/v1/movies'
    return `${path}?${query.toString()}`
  }

  async function loadMovies(nextFilters: MovieFilters = filters) {
    setError('')
    setLoading(true)
    try {
      setMovies(await apiRequest<Movie[]>(listUrl(nextFilters)))
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setLoading(false)
    }
  }

  async function applyFilters(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    await loadMovies(filters)
  }

  async function clearFilters() {
    setView('All movies')
    setCity('')
    setFilters(EMPTY_FILTERS)
    await loadMovies(EMPTY_FILTERS)
  }

  async function showDetails(movieId: number) {
    setError('')
    setBusy(true)
    try {
      const path = isSuperAdmin
        ? `/api/v1/admin/movies/${movieId}`
        : `/api/v1/movies/${movieId}`
      setSelectedMovie(await apiRequest<Movie>(path))
      window.scrollTo(0, 0)
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  function startCreate() {
    setEditing(true)
    setEditingId(null)
    setMovieForm(EMPTY_MOVIE_FORM)
    if (posterInput.current) posterInput.current.value = ''
    setSelectedMovie(null)
    setError('')
    setNotice('')
  }

  function startEdit(movie: Movie) {
    setEditing(true)
    window.scrollTo(0, 0)
    setEditingId(movie.movieId)
    setMovieForm({
      title: movie.title,
      description: movie.description,
      durationMin: String(movie.durationMin),
      language: movie.language ?? '',
      genre: movie.genre ?? '',
      trailerUrl: movie.trailerUrl ?? '',
    })
    if (posterInput.current) posterInput.current.value = ''
    setSelectedMovie(null)
    setError('')
    setNotice('')
  }

  async function saveMovie(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setNotice('')
    setBusy(true)
    const formData = new FormData(event.currentTarget)
    const request = {
      title: formData.get('title'),
      description: formData.get('description'),
      durationMin: Number(formData.get('durationMin')),
      language: formData.get('language'),
      genre: formData.get('genre'),
      trailerUrl: formData.get('trailerUrl') || null,
    }
    const poster = formData.get('poster')
    try {
      const path = editingId === null
        ? '/api/v1/admin/movies'
        : `/api/v1/admin/movies/${editingId}`
      const saved = await apiRequest<Movie>(path, {
        method: editingId === null ? 'POST' : 'PUT',
        body: request,
      })
      let posterError = ''
      if (poster instanceof File && poster.size > 0) {
        const image = new FormData()
        image.append('file', poster)
        try {
          await apiRequest<Movie>(`/api/v1/admin/movies/${saved.movieId}/poster`, {
            method: 'POST',
            body: image,
          })
        } catch (requestError) {
          posterError = messageFor(requestError)
        }
      }
      setEditing(false)
      setEditingId(null)
      setMovieForm(EMPTY_MOVIE_FORM)
      if (posterInput.current) posterInput.current.value = ''
      setNotice(posterError
        ? 'Movie details were saved, but the poster upload failed.'
        : editingId === null ? 'Movie added to the catalogue.' : 'Movie details updated.')
      await Promise.all([loadMovies(), refreshFacets()])
      if (posterError) setError(posterError)
      if (selectedMovie?.movieId === saved.movieId) {
        setSelectedMovie(await apiRequest<Movie>(`/api/v1/admin/movies/${saved.movieId}`))
      }
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function refreshFacets() {
    try {
      const [genreItems, languageItems] = await Promise.all([
        apiRequest<string[]>('/api/v1/movies/genres'),
        apiRequest<string[]>('/api/v1/movies/languages'),
      ])
      setGenres(genreItems)
      setLanguages(languageItems)
    } catch (requestError) {
      setError(messageFor(requestError))
    }
  }

  async function changeStatus(movie: Movie, status: 'ACTIVE' | 'INACTIVE') {
    if (status === 'INACTIVE' && !window.confirm(`Deactivate “${movie.title}”? It will remain in the database.`)) {
      return
    }
    setError('')
    setNotice('')
    setBusy(true)
    try {
      if (status === 'INACTIVE') {
        await apiRequest<Movie>(`/api/v1/admin/movies/${movie.movieId}`, { method: 'DELETE' })
      } else {
        await apiRequest<Movie>(`/api/v1/admin/movies/${movie.movieId}/status`, {
          method: 'PATCH',
          body: { status },
        })
      }
      setNotice(status === 'INACTIVE' ? 'Movie deactivated.' : 'Movie reactivated.')
      setSelectedMovie(null)
      await loadMovies()
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  async function removePoster(movie: Movie) {
    setError('')
    setBusy(true)
    try {
      const updated = await apiRequest<Movie>(`/api/v1/admin/movies/${movie.movieId}/poster`, {
        method: 'DELETE',
      })
      setSelectedMovie(updated)
      setNotice('Poster removed.')
      await loadMovies()
    } catch (requestError) {
      setError(messageFor(requestError))
    } finally {
      setBusy(false)
    }
  }

  const sessions = (movie:Movie) => calendar.filter(s=>s.movie_id===movie.movieId && (!city||s.city===city))
  const link = (movie: Movie) => showLink(movie.title,city,sessions(movie)[0]?.day)
  const visible = movies.filter(m=>{
    if (view==='Upcoming') return upcoming(m)
    if (city && sessions(m).length===0) return false
    if (view==='Trending') return m.recentBookings>0
    if (view==='Popular') return m.bookings>0
    if (view==='Now showing') return sessions(m).length>0
    return true
  })
  if(view==='Trending') visible.sort((a,b)=>b.recentBookings-a.recentBookings)
  if(view==='Popular') visible.sort((a,b)=>b.bookings-a.bookings)
  return (
    <section className="catalogue" aria-label="Movie catalogue">
      {!isSuperAdmin && !selectedMovie && <Spotlight movies={visible} details={showDetails} link={link} />}
      {isSuperAdmin && <div className="catalogue-heading">
        <div>
          <p className="eyebrow">{isSuperAdmin ? 'CATALOGUE ADMINISTRATION' : 'NOW IN THE CATALOGUE'}</p>
          <h2 id="catalogue-heading">{isSuperAdmin ? 'Manage movies' : 'Explore movies'}</h2>
          <p className="muted">
            {isSuperAdmin
              ? 'Add and maintain movie details. Deactivation preserves existing screening and review records.'
              : 'Search by title, narrow by genre or language, and open a movie for its full details.'}
          </p>
        </div>
        {isSuperAdmin && (
          <button type="button" className="button button-primary catalogue-add" onClick={startCreate}>
            Add movie
          </button>
        )}
      </div>}

      {(error || notice) && (
        <div className={error ? 'message message-error' : 'message message-success'} role="status" aria-live="polite">
          {error || notice}
        </div>
      )}

      {isSuperAdmin && !selectedMovie && editing && (
        <article className="panel movie-editor">
          <div className="panel-heading">
            <div>
              <p className="eyebrow">{editingId === null ? 'NEW CATALOGUE ENTRY' : 'EDIT CATALOGUE ENTRY'}</p>
              <h3>{editingId === null ? 'Add a movie' : 'Update movie details'}</h3>
            </div>
            {editingId !== null && (
              <button type="button" className="button button-quiet" onClick={startCreate}>New movie</button>
            )}
          </div>
          <form className="movie-form" onSubmit={saveMovie}>
            <div className="movie-form-grid">
              <div className="movie-form-field">
                <label htmlFor="movieTitle">Title</label>
                <input id="movieTitle" name="title" value={movieForm.title} onChange={(event) => setMovieForm({ ...movieForm, title: event.target.value })} required maxLength={255} />
              </div>
              <div className="movie-form-field">
                <label htmlFor="movieDuration">Duration (minutes)</label>
                <input id="movieDuration" name="durationMin" type="number" min={1} max={1440} value={movieForm.durationMin} onChange={(event) => setMovieForm({ ...movieForm, durationMin: event.target.value })} required />
              </div>
              <div className="movie-form-field">
                <label htmlFor="movieGenre">Genre</label>
                <input id="movieGenre" name="genre" value={movieForm.genre} onChange={(event) => setMovieForm({ ...movieForm, genre: event.target.value })} required maxLength={120} list="movie-genres" />
                <datalist id="movie-genres">{genres.map((genre) => <option key={genre} value={genre} />)}</datalist>
              </div>
              <div className="movie-form-field">
                <label htmlFor="movieLanguage">Language</label>
                <input id="movieLanguage" name="language" value={movieForm.language} onChange={(event) => setMovieForm({ ...movieForm, language: event.target.value })} required maxLength={80} list="movie-languages" />
                <datalist id="movie-languages">
                  {Array.from(new Set([...languages, 'Hindi Dubbed', 'Urdu Dubbed'])).map((language) => <option key={language} value={language} />)}
                </datalist>
                <span className="movie-field-note">Includes Hindi Dubbed and Urdu Dubbed options.</span>
              </div>
              <div className="movie-form-field movie-form-wide">
                <label htmlFor="movieDescription">Description</label>
                <textarea id="movieDescription" name="description" rows={4} value={movieForm.description} onChange={(event) => setMovieForm({ ...movieForm, description: event.target.value })} required maxLength={5000} />
              </div>
              <div className="movie-form-field movie-form-wide">
                <label htmlFor="movieTrailer">Trailer URL <span className="optional">(optional, HTTPS only)</span></label>
                <input id="movieTrailer" name="trailerUrl" type="url" value={movieForm.trailerUrl} onChange={(event) => setMovieForm({ ...movieForm, trailerUrl: event.target.value })} maxLength={2048} placeholder="https://…" />
              </div>
              <div className="movie-form-field movie-form-wide">
                <label htmlFor="moviePoster">Poster <span className="optional">(optional, PNG or JPEG up to 5 MB)</span></label>
                <input ref={posterInput} id="moviePoster" name="poster" type="file" accept="image/png,image/jpeg,.png,.jpg,.jpeg" />
              </div>
            </div>
            <div className="button-row">
              <button type="submit" className="button button-primary" disabled={busy}>
                {busy ? 'Saving…' : editingId === null ? 'Create movie' : 'Save changes'}
              </button>
              {editing && (
                <button type="button" className="button button-quiet" onClick={() => { setEditing(false); setEditingId(null); setMovieForm(EMPTY_MOVIE_FORM); if (posterInput.current) posterInput.current.value = '' }}>
                  Cancel edit
                </button>
              )}
            </div>
          </form>
        </article>
      )}

      {!selectedMovie && <div className="discover">
        <h2 id="collection">Movie collection</h2>
        <select aria-label="Cinema city" value={city} disabled={view==='Upcoming'} onChange={e=>setCity(e.target.value)}>
          <option value="">All cities</option>
          {[...new Set(calendar.map(s=>s.city))].map(c=><option key={c}>{c}</option>)}
        </select>
      </div>}
      {!selectedMovie && !isSuperAdmin && <div className="switches">
        {['All movies','Now showing','Trending','Popular','Upcoming'].map(v=>
          <button key={v} aria-pressed={view===v} onClick={()=>setView(v)}>{v}</button>)}
      </div>}
      {calendarError && <p role="status">City schedules could not load. <a href="/#showtimes">Check showtimes</a></p>}
      {!selectedMovie && <form className="movie-filters" onSubmit={applyFilters}>
        <div className="movie-filter-field movie-search-field">
          <label htmlFor="movieSearch">Search title</label>
          <input id="movieSearch" type="search" value={filters.search} onChange={(event) => setFilters({ ...filters, search: event.target.value })} placeholder="Search movies…" />
        </div>
        <div className="movie-filter-field">
          <label htmlFor="genreFilter">Genre</label>
          <select id="genreFilter" value={filters.genre} onChange={(event) => setFilters({ ...filters, genre: event.target.value })}>
            <option value="">All genres</option>
            {genres.map((genre) => <option key={genre} value={genre}>{genre}</option>)}
          </select>
        </div>
        <div className="movie-filter-field">
          <label htmlFor="languageFilter">Language</label>
          <select id="languageFilter" value={filters.language} onChange={(event) => setFilters({ ...filters, language: event.target.value })}>
            <option value="">All languages</option>
            {Array.from(new Set([...languages, 'Hindi Dubbed', 'Urdu Dubbed'])).map((language) => <option key={language} value={language}>{language}</option>)}
          </select>
        </div>
        <div className="movie-filter-field">
          <label htmlFor="movieSort">Sort by</label>
          <select id="movieSort" value={filters.sort} onChange={(event) => setFilters({ ...filters, sort: event.target.value })}>
            <option value="TITLE_ASC">Title A–Z</option>
            <option value="TITLE_DESC">Title Z–A</option>
            <option value="DURATION_ASC">Shortest first</option>
            <option value="DURATION_DESC">Longest first</option>
          </select>
        </div>
        <div className="movie-filter-actions">
          <button type="submit" className="button button-secondary" disabled={loading}>Apply</button>
          <button type="button" className="button button-quiet" onClick={clearFilters} disabled={loading}>Clear filters</button>
        </div>
      </form>}

      {selectedMovie && (
        <article className="panel movie-details" aria-labelledby="selected-movie-title">
          <div className="panel-heading">
            <div>
              <p className="eyebrow">MOVIE DETAILS</p>
              <h3 id="selected-movie-title">{selectedMovie.title}</h3>
            </div>
            <div className="button-row">
              {isSuperAdmin && (
                <button type="button" className="button button-secondary" onClick={() => startEdit(selectedMovie)}>
                  Edit movie
                </button>
              )}
              <button type="button" className="button button-quiet" onClick={() => setSelectedMovie(null)}>Back to catalogue</button>
            </div>
          </div>
          {upcoming(selectedMovie) ? <p>Upcoming · Booking has not opened</p> :
            <div className="switches">{sessions(selectedMovie).map(s=>
              <a className="action" key={s.branch+s.city} href={showLink(selectedMovie.title,s.city,s.day)}>
                {s.branch} · {s.day} · {s.time} PKT
              </a>)}
              <a className="action" href={link(selectedMovie)}>Find showtimes</a>
            </div>}
          <MovieReviews key={selectedMovie.movieId} movie={selectedMovie.movieId} customer={account?.role === 'CUSTOMER'} />
          <div className="movie-detail-layout">
            {artwork(selectedMovie, isSuperAdmin) && (
              <img
                className="movie-detail-poster"
                src={artwork(selectedMovie, isSuperAdmin)}
                alt={`Poster for ${selectedMovie.title}`}
              />
            )}
            <div>
              <p className="movie-description">{selectedMovie.description || 'No description has been added.'}</p>
              <dl className="movie-metadata">
                <div><dt>Duration</dt><dd>{formatDuration(selectedMovie.durationMin)}</dd></div>
                {selectedMovie.releaseDate && <div><dt>US release</dt><dd>{selectedMovie.releaseDate}</dd></div>}
                {selectedMovie.ageRating && <div><dt>US rating</dt><dd>{selectedMovie.ageRating}</dd></div>}
                <div><dt>Genre</dt><dd>{selectedMovie.genre || 'Not specified'}</dd></div>
                <div><dt>Language</dt><dd>{selectedMovie.language || 'Not specified'}</dd></div>
                {isSuperAdmin && <div><dt>Status</dt><dd>{formatStatus(selectedMovie.status)}</dd></div>}
              </dl>
              {selectedMovie.trailerUrl && (
                <a className="button button-secondary trailer-link" href={selectedMovie.trailerUrl} target="_blank" rel="noopener noreferrer">
                  Watch trailer
                </a>
              )}
              {isSuperAdmin && selectedMovie.posterAvailable && (
                <button
                  type="button"
                  className="button button-quiet"
                  onClick={() => removePoster(selectedMovie)}
                  disabled={busy}
                >
                  Remove poster
                </button>
              )}
            </div>
          </div>
        </article>
      )}

      {!selectedMovie && (
        <>
          <div className="movie-results-heading">
            <h3>{isSuperAdmin ? 'All movies' : 'Available movies'}</h3>
            {!loading && <span>{visible.length} {visible.length === 1 ? 'movie' : 'movies'}</span>}
          </div>
          {loading ? (
            <p className="catalogue-empty" role="status">Loading movies…</p>
          ) : visible.length === 0 && !error ? (
            <div className="catalogue-empty">
              <h4>{view==='Trending' || view==='Popular' ? 'No matching bookings yet' : 'No movies match these filters'}</h4>
              <p>{view==='Trending' ? 'Trending uses confirmed and completed bookings from the last seven days.' : 'Try another title or clear the filters.'}</p>
              <button type="button" className="button button-quiet" onClick={clearFilters}>Clear filters</button>
            </div>
          ) : (
            <div className="movie-grid">
              {visible.map((movie) => (
                <article className="movie-card" key={movie.movieId}>
                  <button className="cover" type="button" aria-label={'Details for ' + movie.title} onClick={() => showDetails(movie.movieId)}>
                    {artwork(movie, isSuperAdmin) ? <img
                      className="movie-card-poster"
                      src={artwork(movie, isSuperAdmin)}
                      alt={`Poster for ${movie.title}`}
                      loading="lazy"
                    /> : <span>{movie.title}</span>}
                  </button>
                  <div className="movie-card-content">
                    <div className="movie-card-title">
                      <h4>{movie.title}</h4>
                      {isSuperAdmin && <span className={`movie-status ${movie.status === 'ACTIVE' ? 'status-active' : 'status-inactive'}`}>{formatStatus(movie.status)}</span>}
                    </div>
                    <p className="movie-card-meta">{movie.genre || 'Genre not set'} · {formatDuration(movie.durationMin)}</p>

                    <div className="movie-card-actions">
                      <button type="button" className="button button-quiet" onClick={() => showDetails(movie.movieId)} disabled={busy}>Details</button>
                      {!isSuperAdmin && (upcoming(movie) ? <small>Coming {movie.releaseDate}</small> : <a href={link(movie)}>Showtimes →</a>)}
                      {isSuperAdmin && (
                        <>
                          <button type="button" className="button button-quiet" onClick={() => startEdit(movie)}>Edit</button>
                          <button
                            type="button"
                            className="button button-quiet"
                            onClick={() => changeStatus(movie, movie.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE')}
                            disabled={busy}
                          >
                            {movie.status === 'ACTIVE' ? 'Deactivate' : 'Reactivate'}
                          </button>
                        </>
                      )}
                    </div>
                  </div>
                </article>
              ))}
            </div>
          )}
        </>
      )}
    </section>
  )
}

function formatDuration(minutes: number) {
  const hours = Math.floor(minutes / 60)
  const remaining = minutes % 60
  if (hours === 0) return `${remaining} min`
  return remaining === 0 ? `${hours} hr` : `${hours} hr ${remaining} min`
}

function formatStatus(status: Movie['status']) {
  return status === 'ACTIVE' ? 'Active' : 'Inactive'
}

function messageFor(error: unknown) {
  return error instanceof ApiError ? error.message : error instanceof Error ? error.message : 'Request failed.'
}
