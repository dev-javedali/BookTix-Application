import { useState } from 'react'
import type { Movie } from './api'
import { artwork, upcoming } from './artwork'

export function Spotlight({ movies, details, link }: { movies: Movie[], link:(m:Movie)=>string, details: (id: number) => void }) {
  const [index, setIndex] = useState(0)
  const picks = movies.filter(movie => artwork(movie)).slice(0, 5)
  if (!picks.length) return null
  const current = index % picks.length
  const movie = picks[current]
  return <section className="spotlight" aria-label="Featured films">
    <img src={artwork(movie)} alt="" fetchPriority="high" />
    <div className="feature-copy" aria-live="polite">
      <p className="eyebrow">FEATURED FILM</p>
      <h1>{movie.title}</h1>
      <strong>{[movie.genre, movie.language, movie.durationMin + ' min'].filter(Boolean).join('   •   ')}</strong>
      <p>{movie.description}</p>
      <div className="feature-actions">
        {!upcoming(movie) && <a className="action" href={link(movie)}>
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
            <path d="M2 5h20v4a3 3 0 0 0 0 6v4H2v-4a3 3 0 0 0 0-6ZM15 5v3m0 2v4m0 2v3"/>
          </svg> Showtimes
        </a>}
        <button onClick={() => details(movie.movieId)}>More info</button>
      </div>
    </div>
    {picks.length > 1 && <div className="slides">
      {picks.map((item, i) => <button key={item.movieId} aria-label={'Feature ' + item.title}
        aria-pressed={i === current} onClick={() => setIndex(i)} />)}
    </div>}
  </section>
}
