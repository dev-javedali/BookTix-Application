import type { Movie } from './api'
import posters from './posters.json'

const images = new Map(Object.entries(posters))
export const showLink = (title: string) => '#showtimes?title=' + encodeURIComponent(title)
export function bundledPoster(title: string) {
  return images.get(title.trim().toLowerCase())
}

export function artwork(movie: Movie, admin = false) {
  if (!movie.posterAvailable) return bundledPoster(movie.title)
  const base = admin && movie.status === 'INACTIVE' ? '/api/v1/admin' : '/api/v1'
  return base + '/movies/' + movie.movieId + '/poster'
}
