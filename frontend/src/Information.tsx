const benefits = [
  ['Discover movies', 'Explore the latest movies, genres, trailers and showtimes.'],
  ['Easy seat selection', 'Choose your favourite seats with an interactive seating layout.'],
  ['Instant digital tickets', 'Access QR codes and downloadable PDF tickets.'],
  ['Manage your bookings', 'View booking history, cancellations and refunds in one place.'],
  ['Multiple cities', 'Find cinema screenings across supported cities in Pakistan.'],
]

export function About() {
  return <section className="info about">
    <p className="eyebrow">ABOUT BOOKTIX</p>
    <h1>Your Cinema Experience Starts Here</h1>
    <p>BookTix is an online movie ticket booking platform designed to make your cinema experience simple, convenient and enjoyable. Discover the latest movies, explore showtimes, choose your favourite seats and book your tickets in just a few clicks.</p>
    <h2>From Seat to Screen</h2>
    <p>Find movies playing in your city, select your preferred cinema and showtime, and reserve up to 12 seats in a single booking. Once your booking is confirmed, access your digital QR tickets and downloadable PDF tickets anytime through your account.</p>
    <h2>Why Choose BookTix?</h2>
    <div className="benefits">{benefits.map(([title, copy])=><article key={title}>
      <h3>{title}</h3><p>{copy}</p>
    </article>)}</div>
    <h2>Our Mission</h2>
    <p>Our mission is to make cinema booking effortless and accessible, so you can spend less time planning and more time enjoying the movies you love.</p>
    <h2>Book your seat. Enjoy the show.</h2>
    <p>Portfolio demo · All payments and refunds are simulated. Times are in PKT.</p>
    <a className="action" href="/#showtimes">Find a show</a>
  </section>
}

export function SupportTopics() {
  return <div className="benefits">
    <article><h3>Booking assistance</h3><p>Tell us the movie, city and showtime if a seat hold or checkout failed.</p></article>
    <article><h3>Cancellations &amp; refunds</h3><p>Check your booking deadline and simulated refund history under Account.</p></article>
    <article><h3>Tickets &amp; QR codes</h3><p>Open My bookings for your QR code or PDF. Never share a ticket code in a support message.</p></article>
    <article><h3>City transfers</h3><p>Choose the original branch and include the destination city and preferred show.</p></article>
  </div>
}
